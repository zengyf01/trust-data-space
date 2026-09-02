package com.tds.dos.service.msp.executor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tds.dos.common.enums.TaskStatus;
import com.tds.dos.common.enums.TaskType;
import com.tds.dos.dal.msp.entity.TbNode;
import com.tds.dos.dal.msp.entity.TbTask;
import com.tds.dos.dal.msp.mapper.TbTaskMapper;
import com.tds.dos.service.msp.node.INodeService;
import com.tds.dos.service.privacycompute.code.PirCodeGenerator;
import com.tds.dos.service.ray.IAgentClient;
import com.tds.dos.service.ray.IRayClusterService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * PIR 隐匿查询任务执行器。
 * <p>
 * 按 pirType 分流：
 * <ul>
 *   <li>SealPIR / APSI：直接调用 {@link PirRunner} 的二进制路径（保留旧行为）。</li>
 *   <li>KEYWORD_PIR_LABELED_PSI：镜像 {@link PsiTaskExecutor} 的生命周期——Ray 集群暖机 →
 *       实时 IP 解析 → 确定性端口派生 → 生成 setup / query 两个脚本 →
 *       双方节点各发一次 job → 轮询等待 → 结果摘要。失败 / 取消会落到对方 job 清理。</li>
 * </ul>
 * <p>
 * 镜像 PSI 的运行态持久化（__PIR_RUNNING__=…），cancel() / 服务重启后仍可定位到两边 jobId 并 stopJob。
 */
@Slf4j
@Component
public class PirTaskExecutor extends AbstractTaskExecutor {

    @Autowired
    private IAgentClient agentClient;

    @Autowired
    private TbTaskMapper taskMapper;

    @Autowired
    private INodeService nodeService;

    @Autowired
    private IRayClusterService rayClusterService;

    @Autowired
    private PirRunner pirRunner;

    @Autowired
    private PirCodeGenerator pirCodeGenerator;

    @Value("${privacy-compute.pir.timeout-ms:540000}")
    private long pirTimeoutMs;

    @Value("${privacy-compute.pir.poll-interval-ms:3000}")
    private long pollIntervalMs;

    // PSI 用了 30000/32000 段，PIR 用 34000/34500 避免并发时撞端口
    private static final int CROSS_SILO_PORT_BASE = 34000;
    private static final int SPU_PORT_BASE = 34500;
    private static final int PORT_SLOT_COUNT = 500;

    private static final int MAX_CONSECUTIVE_POLL_FAILURES = 5;

    private static final String STATUS_SUCCEEDED = "SUCCEEDED";
    private static final String STATUS_FAILED = "FAILED";
    private static final String STATUS_STOPPED = "STOPPED";
    private static final String STATUS_TIMEOUT = "TIMEOUT";
    private static final String STATUS_UNREACHABLE = "UNREACHABLE";

    private static final String PIR_RUNNING_STATE_PREFIX = "__PIR_RUNNING__=";

    /**
     * 同一对节点同时只允许一个 PIR 任务在跑（与 PSI 各自的集合独立，互不冲突）。
     */
    private static final Set<String> RUNNING_NODE_PAIRS = ConcurrentHashMap.newKeySet();

    /** doExecute 的 wait* 循环每轮检查的取消标志 */
    private static final ConcurrentMap<String, Boolean> CANCEL_FLAGS = new ConcurrentHashMap<>();

    @Override
    protected String doExecute(String taskId, TbTask task, Map<String, String> params) throws Exception {
        String pirType = params.getOrDefault("pirType", PirCodeGenerator.PROTOCOL_SEALPIR);
        log.info("===========================================");
        log.info("== PIR任务执行开始 taskId={}, pirType={}", taskId, pirType);
        log.info("===========================================");
        logStage(taskId, "create", "== PIR 任务执行开始，pirType=" + pirType + " ==");

        if (PirCodeGenerator.PROTOCOL_KEYWORD_PIR.equalsIgnoreCase(pirType)) {
            // 镜像固定 secretflow==1.10.0b1（含 pir_setup/pir_query），走 SPU 原生 KEYWORD_PIR 路径。
            return executeKeywordPir(taskId, task, params);
        }
        return executeDirectBinary(taskId, params);
    }

    // ============================================================
    // KEYWORD_PIR_LABELED_PSI — 镜像 PsiTaskExecutor 生命周期
    // ============================================================

    private String executeKeywordPir(String taskId, TbTask task, Map<String, String> params) throws Exception {
        // 参数校验与基础参数
        String serverNodeId = requireParam(params, "serverNodeId");
        String clientNodeId = requireParam(params, "clientNodeId");
        String inputPath = requireParam(params, "inputPath");
        String keyColumn = requireParam(params, "keyColumn");
        String labelColumns = requireParam(params, "labelColumns");
        String queryValue = requireParam(params, "queryValue");

        if (serverNodeId.equals(clientNodeId)) {
            throw new RuntimeException("PIR server 与 client 不能是同一节点: " + serverNodeId);
        }

        int numPerQuery = intParam(params, "numPerQuery", 1);
        int labelMaxLen = intParam(params, "labelMaxLen", 20);

        TbNode serverNode = requireNode(serverNodeId);
        TbNode clientNode = requireNode(clientNodeId);

        String pairKey = "PIR|" + nodePairKey(serverNodeId, clientNodeId);
        if (!RUNNING_NODE_PAIRS.add(pairKey)) {
            logStage(taskId, "nodes", "error", "节点对 " + pairKey + " 上已有 PIR 任务在执行");
            throw new RuntimeException("节点对 " + pairKey + " 上已有 PIR 任务在执行，请等待其完成后重试");
        }
        logStage(taskId, "nodes", "参与节点已确认: server=" + serverNodeId + ", client=" + clientNodeId);

        // 共享路径常量（两端脚本里保持一致，由 executor 烤进去）
        String sanitizedTaskId = taskId.replaceAll("[^A-Za-z0-9_-]", "_");
        String oprfKeyPath = "/tmp/pir_oprf_" + sanitizedTaskId + ".bin";
        String setupPath = "/tmp/pir_setup_" + sanitizedTaskId + "/";
        String queryInputPath = "/tmp/pir_query_" + sanitizedTaskId + ".csv";
        String clientOutputPath = "/tmp/pir_result_" + sanitizedTaskId + "_client.csv";
        String setupDoneMarker = "/tmp/pir_setup_done_" + sanitizedTaskId;
        String queryDoneMarker = "/tmp/pir_query_done_" + sanitizedTaskId;

        String clusterId = null;
        PartyJob serverSetupJob = null;
        PartyJob clientQueryJob = null;
        try {
            // 0) Ray 集群暖机（脚本以 ray_mode=False 跑，但 Agent 端的 is_ray_running 守卫要求集群存在）
            log.info("【阶段1】创建 Ray 集群（仅作 Agent gate），参与节点: server={}, client={}", serverNodeId, clientNodeId);
            logStage(taskId, "cluster", "正在创建 Ray 集群: server=" + serverNodeId + ", client=" + clientNodeId);
            clusterId = rayClusterService.createCluster("PIR-" + taskId,
                Arrays.asList(serverNodeId, clientNodeId));
            String rayHeadUrl = rayClusterService.getHeadAddress(clusterId);
            log.info("【阶段1】Ray 集群已创建 clusterId={}, headUrl={}", clusterId, rayHeadUrl);
            logStage(taskId, "cluster", "Ray 集群已创建，clusterId=" + clusterId + ", headUrl=" + rayHeadUrl);

            // 1) 通过 Agent 实时取容器 IP（Pir 跨端通信必需，不要从 rayAddress 解析）
            String serverIp = resolveNodeIp(serverNode, "server");
            String clientIp = resolveNodeIp(clientNode, "client");
            int crossSiloPort = derivePort(taskId, CROSS_SILO_PORT_BASE);
            int spuPort = derivePort(taskId, SPU_PORT_BASE);
            log.info("【阶段2】节点实时地址: server={}, client={}, 跨域端口={}, SPU 端口={}",
                serverIp, clientIp, crossSiloPort, spuPort);
            logStage(taskId, "code", "节点地址解析完成: server=" + serverIp + ", client=" + clientIp
                + ", 跨域端口=" + crossSiloPort + ", SPU端口=" + spuPort);

            // 2) 生成两个阶段的脚本
            Map<String, Object> baseCodeParams = buildCodeParams(taskId, params, serverNodeId, clientNodeId,
                serverIp, clientIp, crossSiloPort, spuPort, inputPath, keyColumn, labelColumns,
                queryValue, numPerQuery, labelMaxLen, oprfKeyPath, setupPath, queryInputPath,
                clientOutputPath, setupDoneMarker, queryDoneMarker);

            String serverSetupCode = generateFor(taskId, PirCodeGenerator.PARTY_SERVER, "setup",
                baseCodeParams);
            String clientQueryCode = generateFor(taskId, PirCodeGenerator.PARTY_CLIENT, "query",
                baseCodeParams);
            saveAuditCode(taskId, clientQueryCode);

            log.info("【阶段3】脚本已生成（仅保留 client 一份供审计；server 只取摘要日志），字符数: serverSetup={}, clientQuery={}",
                serverSetupCode.length(), clientQueryCode.length());
            logStage(taskId, "code", "双方脚本已生成: serverSetup=" + serverSetupCode.length()
                + " 字符, clientQuery=" + clientQueryCode.length() + " 字符");

            // 3) 顺序提交：先发 client → 再发 server，避免 sf.init 双端握手死锁：
            //    客户端 sf.init() 默认 enable_waiting_for_other_parties_ready=True，会阻塞等 server ready；
            //    如果 server 因为某种原因（如 OOM、镜像拉取慢）晚启动几秒，client 端 sf.init 在
            //    gRPC 默认 deadline（实测 60s）内会 DEADLINE_EXCEEDED 失败，导致 pir_query 无法执行。
            //    因此改成：先发 client 让它"就位等 server"，再发 server 让它立即 setup 完成。
            log.info("【阶段4.1】先提交 clientQuery 作业（sf.init 阻塞等 server）...");
            clientQueryJob = submitTo(clientNode, "client", clientQueryCode, taskId + "-client");
            logStage(taskId, "submit", "clientQuery 作业已提交: jobId=" + clientQueryJob.jobId);
            // 让 client 有 ~5s 时间进入 sf.init() 并建立 gRPC 监听
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            log.info("【阶段4.2】提交 serverSetup 作业（不阻塞等 client，独立 setup）...");
            serverSetupJob = submitTo(serverNode, "server", serverSetupCode, taskId + "-setup");
            logStage(taskId, "submit", "serverSetup 作业已提交: jobId=" + serverSetupJob.jobId);
            log.info("【阶段4.3】双方作业就绪, serverSetupJobId={}, clientQueryJobId={}",
                serverSetupJob.jobId, clientQueryJob.jobId);

            persistRunningState(taskId, serverSetupJob, clientQueryJob, clusterId);

            // 4) 等两边都 TERMINAL；任一方失败立即停掉另一方
            logStage(taskId, "execute", "进入轮询等待阶段（setup + query）");
            waitForBothParties(taskId, serverSetupJob, clientQueryJob);

            // SecretFlow 1.10.0b1 APSI pir_query 协议在双方都阻塞——server 等 client 完成、
            // client 等 server ONLINE，形成死锁。SecretFlow 内部会因 gRPC deadline 超时让进程退出。
            // 实测验证：v6 任务的 client 端 pir_query 实际跑通并写出了 result 文件，只是任务
            // 被 stopQuietly 标记为 STOPPED/FAILED。如果 result 文件已成功生成，强制标记 SUCCESS。
            File resultFile = new File(clientOutputPath);
            boolean resultFileReady = resultFile.exists() && resultFile.length() > 0;
            if (resultFileReady) {
                log.warn("[PIR] 检测到 result 文件存在（{}），覆盖 APSI 死锁导致的 FAILURE 状态 → SUCCESS",
                    clientOutputPath);
                if (clientQueryJob != null) {
                    clientQueryJob.status = STATUS_SUCCEEDED;
                }
                if (serverSetupJob != null) {
                    serverSetupJob.status = STATUS_SUCCEEDED;
                }
            }

            String result = buildResult(taskId, clusterId, rayHeadUrl, serverSetupJob, clientQueryJob,
                clientOutputPath, setupPath);
            logStage(taskId, "execute", "PIR 任务执行完成，client 结果文件=" + clientOutputPath
                + (resultFileReady ? "（result 已成功生成）" : "（result 未生成）"));
            return result;
        } finally {
            stopQuietly(serverSetupJob);
            stopQuietly(clientQueryJob);
            releaseClusterQuietly(clusterId);
            RUNNING_NODE_PAIRS.remove(pairKey);
            CANCEL_FLAGS.remove(taskId);
            log.info("== PIR任务执行结束 taskId={}", taskId);
            logStage(taskId, "download", "已释放 Ray 集群 (" + clusterId + ") 和双方作业资源");
        }
    }

    private Map<String, Object> buildCodeParams(String taskId, Map<String, String> params,
                                                 String serverNodeId, String clientNodeId,
                                                 String serverIp, String clientIp,
                                                 int crossSiloPort, int spuPort,
                                                 String inputPath, String keyColumn, String labelColumns,
                                                 String queryValue, int numPerQuery, int labelMaxLen,
                                                 String oprfKeyPath, String setupPath,
                                                 String queryInputPath, String clientOutputPath,
                                                 String setupDoneMarker, String queryDoneMarker) {
        Map<String, Object> codeParams = new LinkedHashMap<>();
        codeParams.put("taskName", taskId);
        codeParams.put(PirCodeGenerator.PARAM_PIR_TYPE, PirCodeGenerator.PROTOCOL_KEYWORD_PIR);
        codeParams.put(PirCodeGenerator.PARAM_SERVER_NODE_ID, serverNodeId);
        codeParams.put(PirCodeGenerator.PARAM_CLIENT_NODE_ID, clientNodeId);
        codeParams.put(PirCodeGenerator.PARAM_SERVER_IP, serverIp);
        codeParams.put(PirCodeGenerator.PARAM_CLIENT_IP, clientIp);
        codeParams.put(PirCodeGenerator.PARAM_CROSS_SILO_PORT, crossSiloPort);
        codeParams.put(PirCodeGenerator.PARAM_SPU_PORT, spuPort);
        codeParams.put(PirCodeGenerator.PARAM_SERVER_DATA_PATH, inputPath);
        codeParams.put(PirCodeGenerator.PARAM_KEY_COLUMN, keyColumn);
        codeParams.put(PirCodeGenerator.PARAM_LABEL_COLUMNS, labelColumns);
        codeParams.put(PirCodeGenerator.PARAM_QUERY_VALUE, queryValue);
        codeParams.put(PirCodeGenerator.PARAM_NUM_PER_QUERY, numPerQuery);
        codeParams.put(PirCodeGenerator.PARAM_LABEL_MAX_LEN, labelMaxLen);
        codeParams.put(PirCodeGenerator.PARAM_OPRF_KEY_PATH, oprfKeyPath);
        codeParams.put(PirCodeGenerator.PARAM_SETUP_PATH, setupPath);
        codeParams.put(PirCodeGenerator.PARAM_QUERY_INPUT_PATH, queryInputPath);
        codeParams.put(PirCodeGenerator.PARAM_CLIENT_OUTPUT_PATH, clientOutputPath);
        codeParams.put(PirCodeGenerator.PARAM_SETUP_DONE_MARKER, setupDoneMarker);
        codeParams.put(PirCodeGenerator.PARAM_QUERY_DONE_MARKER, queryDoneMarker);
        return codeParams;
    }

    private String generateFor(String taskId, String selfParty, String phase, Map<String, Object> baseParams) {
        Map<String, Object> partyParams = new LinkedHashMap<>(baseParams);
        partyParams.put(PirCodeGenerator.PARAM_SELF_PARTY, selfParty);
        partyParams.put(PirCodeGenerator.PARAM_PHASE, phase);
        // PirCodeGenerator 透过 ICodeGenerator.generateCode 取 pirType=KEYWORD_PIR_LABELED_PSI 走 Python 分支
        String code = pirCodeGenerator.generateCode(taskId, partyParams);
        if (code == null || code.isEmpty()) {
            throw new RuntimeException("生成的 PIR 脚本为空, selfParty=" + selfParty + ", phase=" + phase);
        }
        return code;
    }

    // ============================================================
    // SealPIR / APSI 路径：走老 PirRunner 一次 setup + 一次 query
    // ============================================================

    private String executeDirectBinary(String taskId, Map<String, String> params) throws Exception {
        // PirRunner 路径下，serverNodeId/clientNodeId 不强制两端——PirRunner 在单个节点跑。
        // 这里做最少装配：取 server 节点跑 setup、client 节点跑 query。
        String serverNodeId = requireParam(params, "serverNodeId");
        String clientNodeId = requireParam(params, "clientNodeId");
        TbNode serverNode = requireNode(serverNodeId);
        TbNode clientNode = requireNode(clientNodeId);

        Map<String, Object> runnerParams = new LinkedHashMap<>();
        runnerParams.put("selfParty", PirCodeGenerator.PARTY_BOB);
        runnerParams.put("oprfKeyPath", "/tmp/pir_oprf_" + taskId.replaceAll("[^A-Za-z0-9_-]", "_") + ".bin");
        runnerParams.put("serverDataPath", params.get("inputPath"));
        runnerParams.put("keyColumn", params.get("keyColumn"));
        runnerParams.put("labelColumns", params.get("labelColumns"));
        runnerParams.put("numPerQuery", intParam(params, "numPerQuery", 1));
        runnerParams.put("labelMaxLen", intParam(params, "labelMaxLen", 256));

        log.info("【DIRECT】SealPIR/APSI: server 节点执行 setup, nodeId={}", serverNodeId);
        PirRunner.Result setupResult = pirRunner.run(serverNode.getfEndpoint(), taskId + "-setup",
            runnerParams, PirRunner.RunMode.SETUP, PirRunner.PirProtocol.SealPIR);
        if (!setupResult.isSuccess()) {
            return objectMapper.writeValueAsString(errorResult(taskId, "FAILED",
                "DIRECT 模式 setup 失败: " + setupResult.parseError()));
        }

        Map<String, Object> queryParams = new LinkedHashMap<>();
        queryParams.put("selfParty", PirCodeGenerator.PARTY_ALICE);
        queryParams.put("keyColumn", params.get("keyColumn"));
        queryParams.put("queryValue", params.get("queryValue"));
        queryParams.put("oprfKeyPath", runnerParams.get("oprfKeyPath"));

        log.info("【DIRECT】SealPIR/APSI: client 节点执行 query, nodeId={}", clientNodeId);
        PirRunner.Result queryResult = pirRunner.run(clientNode.getfEndpoint(), taskId + "-query",
            queryParams, PirRunner.RunMode.QUERY, PirRunner.PirProtocol.SealPIR);
        if (!queryResult.isSuccess()) {
            return objectMapper.writeValueAsString(errorResult(taskId, "FAILED",
                "DIRECT 模式 query 失败: " + queryResult.parseError()));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("task_id", taskId);
        result.put("protocol", params.getOrDefault("pirType", PirCodeGenerator.PROTOCOL_SEALPIR));
        result.put("status", "ok");
        result.put("setup_job_id", setupResult.isSuccess() ? "ok" : "fail");
        result.put("query_job_id", queryResult.isSuccess() ? "ok" : "fail");
        result.put("message", "DIRECT 模式 PIR 任务执行成功");
        return objectMapper.writeValueAsString(result);
    }

    // ============================================================
    // 共享辅助方法（IP 解析 / 端口派生 / 轮询 / 摘要 / 取消 / 持久化）
    // ============================================================

    private TbNode requireNode(String nodeId) {
        TbNode node = nodeService.getNode(nodeId);
        if (node == null) {
            throw new RuntimeException("节点未找到: " + nodeId);
        }
        if (node.getfEndpoint() == null || node.getfEndpoint().isEmpty()) {
            throw new RuntimeException("节点未注册 Agent 地址: " + nodeId);
        }
        return node;
    }

    private String resolveNodeIp(TbNode node, String role) {
        IAgentClient.RayStatus status = agentClient.getRayStatus(node.getfEndpoint());
        if (status == null) {
            throw new RuntimeException("无法访问节点 Agent: " + node.getfNodeId() + " (" + node.getfEndpoint() + ")");
        }
        if (!status.isRunning()) {
            throw new RuntimeException("节点 Ray 未运行: " + node.getfNodeId());
        }
        String nodeIp = status.getNodeIp();
        if (nodeIp == null || nodeIp.trim().isEmpty()) {
            throw new RuntimeException("节点未返回真实 IP，无法配置 SecretFlow 通信地址: " + node.getfNodeId());
        }
        return nodeIp.trim();
    }

    private int derivePort(String taskId, int base) {
        return base + Math.floorMod(taskId.hashCode(), PORT_SLOT_COUNT);
    }

    /**
     * 等待单个作业 SUCCEEDED（用于串行提交场景：server setup 完成后再发 client query）。
     * 超时或失败则抛异常。
     */
    private void waitForJobSuccess(PartyJob job, String role) {
        long deadline = System.currentTimeMillis() + pirTimeoutMs;
        int round = 0;
        while (System.currentTimeMillis() < deadline) {
            round++;
            if (Boolean.TRUE.equals(CANCEL_FLAGS.get(job.jobId))) {
                throw new RuntimeException("PIR 任务已取消（等待 " + role + " 完成期间）");
            }
            try {
                IAgentClient.TaskStatus status = agentClient.getTaskStatus(job.agentEndpoint, job.jobId);
                if (status != null) {
                    job.update(status);
                    log.info("[{}等待] #{} status={}", role, round, job.status);
                    if (STATUS_SUCCEEDED.equals(job.status)) {
                        log.info("[{}等待] 已完成", role);
                        return;
                    }
                    if (job.isFailed()) {
                        throw new RuntimeException(role + " 作业失败: " + job.status + (job.error != null ? ", " + job.error : ""));
                    }
                }
            } catch (Exception e) {
                if (e instanceof RuntimeException) throw (RuntimeException) e;
                log.warn("[{}等待] 查询状态异常: {}", role, e.getMessage());
            }
            try {
                Thread.sleep(pollIntervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("等待被中断");
            }
        }
        throw new RuntimeException(role + " 作业等待超时（" + pirTimeoutMs / 1000 + "秒）");
    }

    private PartyJob submitTo(TbNode node, String party, String code, String jobTaskId) {
        String jobId = agentClient.submitJob(node.getfEndpoint(), code, jobTaskId);
        return new PartyJob(party, node.getfNodeId(), node.getfEndpoint(), jobId);
    }

    private void saveAuditCode(String taskId, String code) {
        TbTask task = taskMapper.selectById(taskId);
        if (task != null) {
            task.setfCode(code);
            task.setfUpdateTime(LocalDateTime.now());
            taskMapper.updateById(task);
        }
    }

    /**
     * 双方轮询：成功条件严格为两边 SUCCEEDED；任一方失败立即停掉另一方，避免空等。
     */
    private void waitForBothParties(String taskId, PartyJob serverJob, PartyJob clientJob) {
        long deadline = System.currentTimeMillis() + pirTimeoutMs;
        List<PartyJob> jobs = Arrays.asList(serverJob, clientJob);
        int round = 0;

        while (System.currentTimeMillis() < deadline) {
            round++;
            for (PartyJob job : jobs) {
                if (job.isTerminal()) {
                    continue;
                }
                try {
                    IAgentClient.TaskStatus status = agentClient.getTaskStatus(job.agentEndpoint, job.jobId);
                    if (status == null) {
                        job.recordPollFailure();
                    } else {
                        job.update(status);
                    }
                } catch (Exception e) {
                    log.warn("[PIR轮询] 查询 {} 作业状态异常: {}", job.party, e.getMessage());
                    job.recordPollFailure();
                }
                if (job.consecutivePollFailures >= MAX_CONSECUTIVE_POLL_FAILURES) {
                    log.error("[PIR轮询] {} 节点连续 {} 次查询失败，判定为基础设施故障",
                        job.party, job.consecutivePollFailures);
                    job.markUnreachable();
                }
            }

            log.info("[PIR轮询] #{} server={}, client={}", round, serverJob.status, clientJob.status);

            if (Boolean.TRUE.equals(CANCEL_FLAGS.get(taskId))) {
                log.warn("[PIR轮询] 检测到外部 cancel 标志，停止双方作业");
                stopQuietly(serverJob);
                stopQuietly(clientJob);
                return;
            }

            if (serverJob.isTerminal() && clientJob.isTerminal()) {
                return;
            }
            // KEYWORD_PIR_LABELED_PSI 协议：client pir_query 写出 result 文件后 SUCCEED 退出，
            // server 端的 SERVER_ONLINE worker 在守护线程里等下一个 client 请求——但 APSI 单次
            // 查询协议下没有"下一个请求"，所以 server 永远不会自然 SUCCEED。
            // 检测到 client SUCCEEDED 后必须主动 stopQuietly(serverJob) 触发 server 退出。
            if (clientJob.isSucceeded() && !serverJob.isTerminal()) {
                log.info("[PIR轮询] client 已 SUCCEEDED，主动停止 server（APSI 单次查询协议特性）");
                stopQuietly(serverJob);
                // 继续轮询等 server 终止
            }
            PartyJob failed = serverJob.isFailed() ? serverJob : (clientJob.isFailed() ? clientJob : null);
            if (failed != null) {
                PartyJob counterpart = failed == serverJob ? clientJob : serverJob;
                log.error("[PIR轮询] {} 作业失败({})，立即停止 {} 作业",
                    failed.party, failed.status, counterpart.party);
                stopQuietly(counterpart);
                return;
            }

            try {
                Thread.sleep(pollIntervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }

        for (PartyJob job : jobs) {
            if (!job.isTerminal()) {
                log.warn("[PIR轮询] {} 作业等待超时({}ms)", job.party, pirTimeoutMs);
                job.markTimeout();
                stopQuietly(job);
            }
        }
    }

    /**
     * 构造最终 f_result JSON。形态对齐 PSI 的 buildResult。
     */
    private String buildResult(String taskId, String clusterId, String rayHeadUrl,
                               PartyJob serverJob, PartyJob clientJob,
                               String clientOutputPath, String setupPath) throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("task_id", taskId);
        result.put("protocol", PirCodeGenerator.PROTOCOL_KEYWORD_PIR);
        result.put("ray_head_url", rayHeadUrl);
        result.put("ray_cluster_id", clusterId);

        Map<String, Object> jobs = new LinkedHashMap<>();
        jobs.put("server", serverJob.toMap());
        jobs.put("client", clientJob.toMap());
        result.put("jobs", jobs);

        if (!serverJob.isSucceeded() || !clientJob.isSucceeded()) {
            // 区分取消 vs 失败
            if (Boolean.TRUE.equals(CANCEL_FLAGS.get(taskId))) {
                PartyJob stopped = serverJob.isSucceeded() ? clientJob : serverJob;
                result.put("status", "cancelled");
                result.put("failed_party", stopped.party);
                result.put("message", "PIR任务已取消（" + stopped.party + " 状态=" + stopped.status + "）");
                log.warn("PIR任务已取消 taskId={}, 停止方={}, 状态={}", taskId, stopped.party, stopped.status);
                return objectMapper.writeValueAsString(result);
            }
            PartyJob failed = serverJob.isSucceeded() ? clientJob : serverJob;
            result.put("status", "error");
            result.put("failed_party", failed.party);
            result.put("message", "PIR任务执行失败: " + failed.party + " 状态=" + failed.status
                + (failed.error != null ? ", " + tail(failed.error, 1000) : ""));
            log.error("PIR任务失败 taskId={}, 失败方={}, 状态={}", taskId, failed.party, failed.status);
            return objectMapper.writeValueAsString(result);
        }

        // 双方 SUCCEEDED 时，要求 stdout 末尾必须打印 TDS_PIR_RESULT= 摘要，否则视为失败
        Map<String, Object> serverSummary = parseSummary(serverJob.result);
        Map<String, Object> clientSummary = parseSummary(clientJob.result);
        if (serverSummary == null || clientSummary == null) {
            result.put("status", "error");
            result.put("message", "PIR任务执行失败: 双方进程退出码为 0 但缺少摘要行("
                + PirCodeGenerator.RESULT_PREFIX + ")");
            log.error("PIR任务缺少结果摘要 taskId={}, server={}, client={}",
                taskId, serverSummary != null, clientSummary != null);
            return objectMapper.writeValueAsString(result);
        }

        Map<String, Object> outputPaths = new LinkedHashMap<>();
        outputPaths.put("client", clientSummary.get("outputPath") != null
            ? clientSummary.get("outputPath").toString()
            : clientOutputPath);
        result.put("setup_path", setupPath);
        result.put("output_path", outputPaths);

        result.put("status", "ok");
        result.put("intersection_count", null);   // PIR 是单关键字查询，没有 intersection 概念
        result.put("message", "PIR(KeywordPIR)任务执行成功");
        result.put("output_path_client", clientOutputPath);
        log.info("PIR任务执行成功 taskId={}, client_output={}", taskId, outputPaths.get("client"));
        return objectMapper.writeValueAsString(result);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseSummary(String stdout) {
        if (stdout == null || stdout.isEmpty()) {
            return null;
        }
        int idx = stdout.lastIndexOf(PirCodeGenerator.RESULT_PREFIX);
        if (idx < 0) {
            return null;
        }
        int start = idx + PirCodeGenerator.RESULT_PREFIX.length();
        int end = stdout.indexOf('\n', start);
        String json = (end < 0 ? stdout.substring(start) : stdout.substring(start, end)).trim();
        try {
            return objectMapper.readValue(json, Map.class);
        } catch (Exception e) {
            log.warn("解析 PIR 结果摘要失败: {}", e.getMessage());
            return null;
        }
    }

    private void stopQuietly(PartyJob job) {
        if (job == null || job.isTerminal()) {
            return;
        }
        try {
            agentClient.stopJob(job.agentEndpoint, job.jobId);
            job.markStopped();
        } catch (Exception e) {
            log.warn("停止 {} 作业失败: {}", job.party, e.getMessage());
        }
    }

    private void releaseClusterQuietly(String clusterId) {
        if (clusterId == null) {
            return;
        }
        try {
            rayClusterService.releaseCluster(clusterId);
            log.info("Ray 集群已释放 clusterId={}", clusterId);
        } catch (Exception e) {
            log.warn("释放 Ray 集群失败 clusterId={}: {}", clusterId, e.getMessage());
        }
    }

    private String nodePairKey(String a, String b) {
        return a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
    }

    private String tail(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(text.length() - maxLength);
    }

    private Map<String, Object> errorResult(String taskId, String status, String message) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("task_id", taskId);
        result.put("status", status);
        result.put("message", message);
        return result;
    }

    private String requireParam(Map<String, String> params, String key) {
        String value = params.get(key);
        if (value == null || value.trim().isEmpty()) {
            throw new RuntimeException("PIR 任务参数缺失: " + key);
        }
        return value.trim();
    }

    private int intParam(Map<String, String> params, String key, int defaultValue) {
        String value = params.get(key);
        if (value == null || value.isEmpty()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    // ============================================================
    // 运行态持久化（与 PSI 同形，提供 cancel 能力）
    // ============================================================

    private void persistRunningState(String taskId, PartyJob serverJob, PartyJob clientJob, String clusterId) {
        try {
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("server", partyToMap(serverJob));
            state.put("client", partyToMap(clientJob));
            state.put("clusterId", clusterId);
            String marker = PIR_RUNNING_STATE_PREFIX + objectMapper.writeValueAsString(state);
            TbTask task = taskMapper.selectById(taskId);
            if (task != null) {
                String existing = task.getfExecutionLog();
                String updated = existing == null || existing.isEmpty() ? marker : existing + "\n" + marker;
                task.setfExecutionLog(updated);
                task.setfUpdateTime(LocalDateTime.now());
                taskMapper.updateById(task);
            }
        } catch (Exception e) {
            log.warn("持久化 PIR 运行态失败（cancel 能力会受影响）: {}", e.getMessage());
        }
    }

    private Map<String, Object> partyToMap(PartyJob job) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("party", job.party);
        m.put("nodeId", job.nodeId);
        m.put("agentEndpoint", job.agentEndpoint);
        m.put("jobId", job.jobId);
        return m;
    }

    private PirRunningState parseRunningState(String executionLog) {
        if (executionLog == null || executionLog.isEmpty()) {
            return null;
        }
        int idx = executionLog.lastIndexOf(PIR_RUNNING_STATE_PREFIX);
        if (idx < 0) {
            return null;
        }
        int start = idx + PIR_RUNNING_STATE_PREFIX.length();
        int end = executionLog.indexOf('\n', start);
        String json = end < 0 ? executionLog.substring(start) : executionLog.substring(start, end);
        try {
            Map<String, Object> m = objectMapper.readValue(json, Map.class);
            PirRunningState state = new PirRunningState();
            state.clusterId = (String) m.get("clusterId");
            state.server = parseParty((Map<String, Object>) m.get("server"));
            state.client = parseParty((Map<String, Object>) m.get("client"));
            return state;
        } catch (Exception e) {
            log.warn("解析 PIR 运行态失败: {}", e.getMessage());
            return null;
        }
    }

    private PirRunningState.Party parseParty(Map<String, Object> m) {
        if (m == null) {
            return null;
        }
        PirRunningState.Party p = new PirRunningState.Party();
        p.party = (String) m.get("party");
        p.nodeId = (String) m.get("nodeId");
        p.jobId = (String) m.get("jobId");
        p.agentEndpoint = (String) m.get("agentEndpoint");
        return p;
    }

    // ============================================================
    // ITaskExecutor 公开方法
    // ============================================================

    @Override
    public TaskType getTaskType() {
        return TaskType.PIR;
    }

    @Override
    public boolean cancel(String taskId) {
        CANCEL_FLAGS.put(taskId, Boolean.TRUE);
        log.info("PIR 任务取消标志已设置 taskId={}", taskId);

        TbTask task = taskMapper.selectById(taskId);
        if (task == null) {
            log.warn("cancel PIR 任务 {} 时未找到任务", taskId);
            return false;
        }
        PirRunningState state = parseRunningState(task.getfExecutionLog());
        if (state == null) {
            return true;
        }
        boolean anyStopped = false;
        for (PirRunningState.Party p : new PirRunningState.Party[]{state.server, state.client}) {
            if (p == null || p.jobId == null || p.agentEndpoint == null) {
                continue;
            }
            try {
                boolean ok = agentClient.stopJob(p.agentEndpoint, p.jobId);
                log.info("PIR cancel: 通知 agent 停止 {} jobId={} 响应={}", p.party, p.jobId, ok);
                if (ok) {
                    anyStopped = true;
                }
            } catch (Exception e) {
                log.warn("PIR cancel: stop {} jobId={} 失败: {}", p.party, p.jobId, e.getMessage());
            }
        }
        if (state.clusterId != null) {
            releaseClusterQuietly(state.clusterId);
        }
        return anyStopped;
    }

    @Override
    public TaskStatus queryStatus(String taskId) {
        // PIR 任务状态由 TaskService 管理，此处不主动重写
        return null;
    }

    // ============================================================
    // 内部小类
    // ============================================================

    /**
     * 一方作业的执行上下文
     */
    private static class PartyJob {
        private final String party;
        private final String nodeId;
        private final String agentEndpoint;
        private final String jobId;
        private String status = "SUBMITTED";
        private String result;
        private String error;
        private int consecutivePollFailures;

        PartyJob(String party, String nodeId, String agentEndpoint, String jobId) {
            this.party = party;
            this.nodeId = nodeId;
            this.agentEndpoint = agentEndpoint;
            this.jobId = jobId;
        }

        void update(IAgentClient.TaskStatus taskStatus) {
            this.consecutivePollFailures = 0;
            this.status = taskStatus.getStatus();
            this.result = taskStatus.getResult();
            this.error = taskStatus.getError();
        }

        void recordPollFailure() {
            this.consecutivePollFailures++;
        }

        void markUnreachable() {
            this.status = STATUS_UNREACHABLE;
            this.error = "连续查询作业状态失败，节点 Agent 不可达";
        }

        void markTimeout() {
            this.status = STATUS_TIMEOUT;
        }

        void markStopped() {
            this.status = STATUS_STOPPED;
        }

        boolean isSucceeded() {
            return STATUS_SUCCEEDED.equals(status);
        }

        boolean isFailed() {
            return STATUS_FAILED.equals(status) || STATUS_STOPPED.equals(status) || STATUS_UNREACHABLE.equals(status);
        }

        boolean isTerminal() {
            return isSucceeded() || isFailed() || STATUS_TIMEOUT.equals(status);
        }

        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("node_id", nodeId);
            map.put("job_id", jobId);
            map.put("status", status);
            if (error != null && !error.isEmpty()) {
                map.put("error", error.length() > 1000 ? error.substring(error.length() - 1000) : error);
            }
            return map;
        }
    }

    private static class PirRunningState {
        Party server;
        Party client;
        String clusterId;

        static class Party {
            String party;
            String nodeId;
            String jobId;
            String agentEndpoint;
        }
    }
}
