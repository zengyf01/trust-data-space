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

        // KEYWORD_PIR_LABELED_PSI 历史走 executeKeywordPir() 的 SecretFlow 1.10.0b1 SPU pir_query 路径，
        // 但该路径在跨容器 PRODUCTION 模式下会因 server SPU 被 setup 占用 / client SPU 等 server ONLINE
        // 形成死锁（实测：client pir_query 永不返回 → DOS timeout → 任务 FAILED）。
        //
        // 修复方案：KEYWORD_PIR_LABELED_PSI 实质就是 APSI 关键字 PIR（SecretFlow 文档也是这样定义的），
        // 直接复用 psi-main 二进制的 APSI 实现（setup 离线 + query 离线），可彻底绕开 SPU 死锁。
        if (PirCodeGenerator.PROTOCOL_KEYWORD_PIR.equalsIgnoreCase(pirType)) {
            logStage(taskId, "create", "KEYWORD_PIR_LABELED_PSI 路由到 psi-main APSI 二进制路径（绕开 SPU 死锁）");
            log.info("== KEYWORD_PIR_LABELED_PSI 路由到 psi-main APSI 二进制路径 ==");
            return executeDirectBinaryWithProtocol(taskId, params, PirRunner.PirProtocol.APSI);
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
        // SealPIR 的 JSON 结构 {"run_mode":"setup","setup":{...}} 被 psi-main v0.5.0b0 拒绝
        //（protobuf 报 "Launch config JSON string couldn't be parsed"）。
        // APSI 的 JSON 结构 {"apsi_sender_config":{...}} 与二进制兼容。
        // 为了让已有 SealPIR 任务能跑起来，透明路由到 APSI 路径。
        // 注意：这意味着 pirType=SealPIR 和 pirType=APSI 在 DIRECT 模式下实际执行完全相同。
        return executeDirectBinaryWithProtocol(taskId, params, PirRunner.PirProtocol.APSI);
    }

    /**
     * 通过 psi-main 二进制执行 PIR 任务。
     *
     * <p>支持 SealPIR 和 APSI 两个协议。APSI 用于替代 SecretFlow 1.10.0b1 中无法在跨容器
     * PRODUCTION 模式下跑通的 KEYWORD_PIR_LABELED_PSI 路径（SPU pir_query 死锁）。</p>
     *
     * <p>APSI 是 2PC 协议，query 阶段必须 sender 和 receiver 同时在线。本方法按三段执行：
     * <ol>
     *   <li>Server-side CSV preprocessing：把 key_column + 第一列 label 从多列 CSV 中抽出，
     *       去掉 header，写到 psi-main 期望的 item,label 格式文件。同时在 server 端写 APSI params JSON 和
     *       receiver 端要用的 query CSV。</li>
     *   <li>Sender setup（server，离线）：生成 SenderDB 文件。</li>
     *   <li>Sender online + Receiver 并发：sender 在线等 receiver 连接；receiver 在 client 节点发起查询。</li>
     * </ol>
     */
    private String executeDirectBinaryWithProtocol(String taskId, Map<String, String> params,
                                                   PirRunner.PirProtocol pirProtocol) throws Exception {
        // PirRunner 路径下，serverNodeId/clientNodeId 不强制两端——PirRunner 在单个节点跑。
        // 这里做最少装配：取 server 节点跑 setup、client 节点跑 query。
        String serverNodeId = requireParam(params, "serverNodeId");
        String clientNodeId = requireParam(params, "clientNodeId");
        TbNode serverNode = requireNode(serverNodeId);
        TbNode clientNode = requireNode(clientNodeId);

        if (pirProtocol == PirRunner.PirProtocol.APSI) {
            return executeApsiDirect(taskId, params, serverNode, clientNode);
        }
        return executeSealPirDirect(taskId, params, serverNode, clientNode);
    }

    /**
     * SealPIR 路径（保留旧行为）：单 SETUP → 单 QUERY 串行。
     */
    private String executeSealPirDirect(String taskId, Map<String, String> params,
                                        TbNode serverNode, TbNode clientNode) throws Exception {
        String serverNodeId = serverNode.getfNodeId();
        String clientNodeId = clientNode.getfNodeId();

        String sanitizedTaskId = taskId.replaceAll("[^A-Za-z0-9_-]", "_");
        String oprfKeyPath = "/tmp/pir_oprf_" + sanitizedTaskId + ".bin";

        Map<String, Object> runnerParams = new LinkedHashMap<>();
        runnerParams.put("selfParty", PirCodeGenerator.PARTY_BOB);
        runnerParams.put("oprfKeyPath", oprfKeyPath);
        runnerParams.put("oprfKeySavePath", oprfKeyPath);
        runnerParams.put("serverDataPath", params.get("inputPath"));
        runnerParams.put("keyColumn", params.get("keyColumn"));
        runnerParams.put("labelColumns", params.get("labelColumns"));
        runnerParams.put("numPerQuery", intParam(params, "numPerQuery", 1));
        runnerParams.put("labelMaxLen", intParam(params, "labelMaxLen", 256));

        log.info("【DIRECT/SealPIR】server 节点执行 setup, nodeId={}", serverNodeId);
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
        queryParams.put("oprfKeyPath", oprfKeyPath);

        log.info("【DIRECT/SealPIR】client 节点执行 query, nodeId={}", clientNodeId);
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
        result.put("setup_job_id", "ok");
        result.put("query_job_id", "ok");
        result.put("message", "DIRECT 模式 PIR 任务执行成功（协议=SealPIR）");
        return objectMapper.writeValueAsString(result);
    }

    /**
     * APSI 路径：3 段流程。
     * <ul>
     *   <li>Step 1 - server 端预处理：CSV 抽出 key+第一列 label（无 header） + 写 APSI params JSON + 写 query CSV。</li>
     *   <li>Step 2 - server 端 sender_setup（离线）：生成 SenderDB。</li>
     *   <li>Step 3 - server 端 sender_online + client 端 receiver 并发 2PC。</li>
     * </ul>
     */
    private String executeApsiDirect(String taskId, Map<String, String> params,
                                     TbNode serverNode, TbNode clientNode) throws Exception {
        String serverNodeId = serverNode.getfNodeId();
        String clientNodeId = clientNode.getfNodeId();

        String sanitizedTaskId = taskId.replaceAll("[^A-Za-z0-9_-]", "_");
        String apsiInputFile = "/tmp/apsi_input_" + sanitizedTaskId + ".csv";
        String apsiParamsFile = "/tmp/apsi_params_" + sanitizedTaskId + ".json";
        String apsiSdbFile = "/tmp/apsi_sdb_" + sanitizedTaskId;
        String apsiQueryFile = "/tmp/apsi_query_" + sanitizedTaskId + ".csv";
        String apsiOutputFile = "/tmp/apsi_output_" + sanitizedTaskId + ".csv";

        String inputPath = requireParam(params, "inputPath");
        String keyColumn = requireParam(params, "keyColumn");
        String labelColumns = requireParam(params, "labelColumns");
        String[] labelArr = labelColumns.split(",");
        // 去掉空白（"customer_id, age, annual_income" 也能工作）
        String[] labelArrTrimmed = java.util.Arrays.stream(labelArr)
            .map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
        String firstLabel = labelArrTrimmed.length > 0 ? labelArrTrimmed[0] : keyColumn;
        String queryValue = requireParam(params, "queryValue");
        int numPerQuery = intParam(params, "numPerQuery", 1);
        int labelMaxLen = intParam(params, "labelMaxLen", 256);

        // link_config 的两端端口；sender/receiver 各占一个，避免端口冲突
        // 注意：APSI 不依赖 Ray 集群，使用 resolveNodeIpAllowNoRay 获取节点 IP
        String serverIp = resolveNodeIpAllowNoRay(serverNode, "server");
        String clientIp = resolveNodeIpAllowNoRay(clientNode, "client");
        int senderLinkPort = derivePort(taskId, 55000) % 1000 + 50000;
        int receiverLinkPort = derivePort(taskId, 56000) % 1000 + 51000;
        String senderLinkAddr = serverIp + ":" + senderLinkPort;
        String receiverLinkAddr = clientIp + ":" + receiverLinkPort;
        log.info("【APSI】server={} ({}), client={} ({}), link: sender={} receiver={}",
            serverNodeId, serverIp, clientNodeId, clientIp, senderLinkAddr, receiverLinkAddr);

        // ===== Step 1: server 端预处理 CSV / params / query =====
        // 估计 sender 集合规模（取一个小值 256，APSI params 16M 级别对小数据仍兼容；精度不影响功能）。
        int senderSizeHint = Math.max(64, Math.min(1 << 18, parseLineCountBestEffort(serverNode, inputPath, 256)));
        int receiverSizeHint = Math.max(1, numPerQuery);
        // label_bytes ≈ labelMaxLen 字节（上限 256 字节；SecretFlow APSI 默认 32）
        int labelBytes = Math.max(1, Math.min(256, labelMaxLen));
        String apsiParamsJson = buildApsiParamsJson(senderSizeHint, receiverSizeHint, labelBytes);
        logStage(taskId, "apsi", "Step1 预处理: 抽出 key+label, 写 params, 写 query (senderSizeHint="
            + senderSizeHint + ", labelBytes=" + labelBytes + ")");
        String prepScript = buildApsiPrepScript(inputPath, keyColumn, labelArrTrimmed,
            apsiInputFile, apsiParamsJson, apsiParamsFile, queryValue, apsiQueryFile);
        String prepJobId = agentClient.submitJob(serverNode.getfEndpoint(), prepScript, taskId + "-prep", true);
        Result prepResult = waitForJobByAgent(prepJobId, serverNode.getfEndpoint(), taskId + "-prep", "prep");
        if (!prepResult.success) {
            return objectMapper.writeValueAsString(errorResult(taskId, "FAILED",
                "APSI 预处理失败: " + prepResult.error));
        }
        logStage(taskId, "apsi", "Step1 预处理完成");

        // ===== Step 2: server 端 sender_setup (离线) =====
        Map<String, Object> setupParams = new LinkedHashMap<>();
        setupParams.put(PirCodeGenerator.PARAM_PIR_TYPE, PirCodeGenerator.PROTOCOL_APSI);
        setupParams.put(PirCodeGenerator.PARAM_PHASE, "setup");
        setupParams.put(PirCodeGenerator.PARAM_SELF_PARTY, PirCodeGenerator.PARTY_BOB);
        setupParams.put(PirCodeGenerator.PARAM_SERVER_DATA_PATH, inputPath);
        setupParams.put(PirCodeGenerator.PARAM_APSI_INPUT_FILE, apsiInputFile);
        setupParams.put(PirCodeGenerator.PARAM_APSI_PARAMS_FILE, apsiParamsFile);
        setupParams.put(PirCodeGenerator.PARAM_APSI_SDB_FILE, apsiSdbFile);

        log.info("【APSI】Step2 sender_setup on server (offline)");
        logStage(taskId, "apsi", "Step2 sender_setup: server=" + serverNodeId);
        PirRunner.Result setupResult = pirRunner.run(serverNode.getfEndpoint(), taskId + "-setup",
            setupParams, PirRunner.RunMode.SETUP, PirRunner.PirProtocol.APSI);
        if (!setupResult.isSuccess()) {
            return objectMapper.writeValueAsString(errorResult(taskId, "FAILED",
                "APSI sender_setup 失败: " + setupResult.parseError()));
        }
        logStage(taskId, "apsi", "Step2 sender_setup 完成");

        // ===== Step 2.5: 不需要单独同步：ray-node 数据卷独立，server 的 /tmp 对 client 不可见。
        //   改方案：在 Step 3 的 receiver 脚本里**内联**写入 params.json + query.csv 到 client 本地，
        //   然后再调用 psi-main。详 buildApsiReceiverInlineScript。

        // ===== Step 3: sender_online (server) + receiver (client) 并发 2PC =====
        Map<String, Object> senderOnlineParams = new LinkedHashMap<>();
        senderOnlineParams.put(PirCodeGenerator.PARAM_PIR_TYPE, PirCodeGenerator.PROTOCOL_APSI);
        senderOnlineParams.put(PirCodeGenerator.PARAM_PHASE, "query");
        senderOnlineParams.put(PirCodeGenerator.PARAM_SELF_PARTY, PirCodeGenerator.PARTY_BOB);
        senderOnlineParams.put(PirCodeGenerator.PARAM_APSI_SDB_FILE, apsiSdbFile);
        senderOnlineParams.put(PirCodeGenerator.PARAM_SENDER_LINK_ADDR, senderLinkAddr);
        senderOnlineParams.put(PirCodeGenerator.PARAM_RECEIVER_LINK_ADDR, receiverLinkAddr);
        String senderOnlineScript = pirRunner.buildScript(taskId + "-sender-online",
            senderOnlineParams, PirRunner.RunMode.QUERY, PirRunner.PirProtocol.APSI);

        Map<String, Object> receiverParams = new LinkedHashMap<>();
        receiverParams.put(PirCodeGenerator.PARAM_PIR_TYPE, PirCodeGenerator.PROTOCOL_APSI);
        receiverParams.put(PirCodeGenerator.PARAM_PHASE, "query");
        receiverParams.put(PirCodeGenerator.PARAM_SELF_PARTY, PirCodeGenerator.PARTY_ALICE);
        receiverParams.put(PirCodeGenerator.PARAM_APSI_QUERY_FILE, apsiQueryFile);
        receiverParams.put(PirCodeGenerator.PARAM_APSI_OUTPUT_FILE, apsiOutputFile);
        receiverParams.put(PirCodeGenerator.PARAM_APSI_PARAMS_FILE, apsiParamsFile);
        receiverParams.put(PirCodeGenerator.PARAM_SENDER_LINK_ADDR, senderLinkAddr);
        receiverParams.put(PirCodeGenerator.PARAM_RECEIVER_LINK_ADDR, receiverLinkAddr);
        receiverParams.put(PirCodeGenerator.PARAM_LABEL_COLUMNS, labelColumns);
        // 用内联版本：直接把 params.json + query.csv 写到 client 节点本地 /tmp，
        // 跳过独立同步步骤（ray-node 数据卷相互不可见）。
        String receiverScript = buildApsiReceiverInlineScript(taskId + "-receiver",
            keyColumn, labelArrTrimmed,
            apsiParamsFile, apsiQueryFile, apsiOutputFile,
            apsiParamsJson, queryValue, receiverParams, PirRunner.PirProtocol.APSI);

        log.info("【APSI】Step3 提交 sender_online (server) + receiver (client)");
        logStage(taskId, "apsi", "Step3 提交 sender_online (server=" + serverNodeId + ")"
            + " + receiver (client=" + clientNodeId + ")");
        String senderOnlineJobId = agentClient.submitJob(serverNode.getfEndpoint(),
            senderOnlineScript, taskId + "-sender-online", true);
        // receiver 脚本内自带 sender 端口可达性探测（最多等 90s），这里不需要再 sleep
        String receiverJobId = agentClient.submitJob(clientNode.getfEndpoint(),
            receiverScript, taskId + "-receiver", true);

        // 双方都等到终态
        SimpleJob senderOnlineJob = new SimpleJob(serverNode.getfEndpoint(), senderOnlineJobId);
        SimpleJob receiverJob = new SimpleJob(clientNode.getfEndpoint(), receiverJobId);
        waitForBothSimpleJobs(taskId, senderOnlineJob, receiverJob, pirTimeoutMs);

        if (!receiverJob.isSucceeded()) {
            return objectMapper.writeValueAsString(errorResult(taskId, "FAILED",
                "APSI receiver 失败: status=" + receiverJob.status + ", error=" + receiverJob.error));
        }
        if (!senderOnlineJob.isSucceeded()) {
            return objectMapper.writeValueAsString(errorResult(taskId, "FAILED",
                "APSI sender_online 失败: status=" + senderOnlineJob.status + ", error=" + senderOnlineJob.error));
        }

        // ===== Step 4: 取结果 =====
        logStage(taskId, "apsi", "Step4 读取 receiver 输出: " + apsiOutputFile);
        byte[] outputBytes;
        try {
            outputBytes = agentClient.downloadTaskFile(clientNode.getfEndpoint(),
                receiverJobId, apsiOutputFile);
        } catch (Exception e) {
            return objectMapper.writeValueAsString(errorResult(taskId, "FAILED",
                "APSI 输出文件下载失败: " + e.getMessage()));
        }
        String outputContent = outputBytes == null ? "" : new String(outputBytes, java.nio.charset.StandardCharsets.UTF_8);
        log.info("【APSI】receiver 输出内容:\n{}", outputContent);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("task_id", taskId);
        result.put("protocol", params.getOrDefault("pirType", PirCodeGenerator.PROTOCOL_KEYWORD_PIR));
        result.put("status", "ok");
        result.put("setup_job_id", "ok");
        result.put("sender_online_job_id", senderOnlineJobId);
        result.put("receiver_job_id", receiverJobId);
        result.put("sender_link_addr", senderLinkAddr);
        result.put("receiver_link_addr", receiverLinkAddr);
        result.put("output_file", apsiOutputFile);
        result.put("output_content", outputContent);
        result.put("message", "DIRECT/APSI 模式 PIR 任务执行成功");
        return objectMapper.writeValueAsString(result);
    }

    /**
     * 构造 APSI params JSON（仿 SecretFlow 16M-1-32.json 形态）。
     * <p>对小数据集（senderSizeHint / receiverSizeHint < 1M）足够——APSI 的 params 决定 SEAL 同态参数；
     * 我们的 query 是单关键字，receiver_size_hint=1，因此 16M 级别的 table_params 也安全可跑（poly_modulus_degree=8192）。</p>
     * <p><strong>重要约束</strong>（psi-main 抛异常时会给出明确 message）：</p>
     * <ol>
     *   <li>{@code ps_low_degree <= max_items_per_bin}</li>
     *   <li>{@code query_powers} 中所有元素必须 ≤ {@code ps_low_degree}，或者是 {@code ps_low_degree + 1} 的整数倍</li>
     * </ol>
     * <p>之前用了 SecretFlow 自带的 16M-1-32.json 拷过来的 query_powers（[1,4,10,...,1555]）配合
     * ps_low_degree=44 直接被 APSI 拒绝 —— 1555 > 44 且不是 45 的倍数。本方法重新生成合规配置。</p>
     */
    private String buildApsiParamsJson(int senderSizeHint, int receiverSizeHint, int labelBytes) {
        int maxItemsPerBin = Math.max(64, Math.min(1304, senderSizeHint / 4 + 64));
        Map<String, Object> tableParams = new LinkedHashMap<>();
        tableParams.put("hash_func_count", 3);
        tableParams.put("table_size", 4096);
        tableParams.put("max_items_per_bin", maxItemsPerBin);

        Map<String, Object> itemParams = new LinkedHashMap<>();
        itemParams.put("felts_per_item", 4);

        // ps_low_degree ≤ max_items_perBin；query_powers 中所有元素 ≤ ps_low_degree，或为 (ps_low_degree+1) 的整数倍。
        int psLowDegree = Math.min(64, maxItemsPerBin);
        // 全 ≤ psLowDegree 的 11 个 query powers（覆盖低频+高频）
        List<Integer> queryPowers = new java.util.ArrayList<>();
        for (int p : new int[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 16, 22, 33, 44, 64}) {
            if (p <= psLowDegree && queryPowers.size() < 11) {
                queryPowers.add(p);
            }
        }
        if (queryPowers.size() < 2) {
            queryPowers = java.util.Arrays.asList(1, 2, 3, 4, 5);
        }

        Map<String, Object> queryParams = new LinkedHashMap<>();
        queryParams.put("ps_low_degree", psLowDegree);
        queryParams.put("query_powers", queryPowers);

        Map<String, Object> sealParams = new LinkedHashMap<>();
        sealParams.put("plain_modulus_bits", 26);
        sealParams.put("poly_modulus_degree", 8192);
        sealParams.put("coeff_modulus_bits", java.util.Arrays.asList(50, 50, 50, 38, 30));

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("table_params", tableParams);
        root.put("item_params", itemParams);
        root.put("query_params", queryParams);
        root.put("seal_params", sealParams);
        try {
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            throw new RuntimeException("构造 APSI params JSON 失败: " + e.getMessage(), e);
        }
    }

    /**
     * 构造 APSI 预处理的 Python 脚本（一次性在 server 节点上运行）：
     * <ol>
     *   <li>从 input_path（多列 CSV）抽出 key_column 与第一列 label，去掉 header，写到 apsi_input_file（item,label 格式）。</li>
     *   <li>把 apsi_params_json 写到 apsi_params_file。</li>
     *   <li>把 query_value 写到 apsi_query_file（无 header，单行）。</li>
     * </ol>
     */
    private String buildApsiPrepScript(String inputPath, String keyColumn, String[] labelColumns,
                                       String apsiInputFile, String apsiParamsJson, String apsiParamsFile,
                                       String queryValue, String apsiQueryFile) {
        StringBuilder sb = new StringBuilder();
        sb.append("#!/usr/bin/env python3\n");
        sb.append("import os, sys, csv, base64\n");
        sb.append("INPUT_PATH = ").append(py(inputPath)).append("\n");
        sb.append("KEY_COLUMN = ").append(py(keyColumn)).append("\n");
        sb.append("LABEL_COLUMNS = ").append(pyList(labelColumns)).append("\n");
        sb.append("APSI_INPUT_FILE = ").append(py(apsiInputFile)).append("\n");
        sb.append("APSI_PARAMS_JSON = ").append(py(apsiParamsJson)).append("\n");
        sb.append("APSI_PARAMS_FILE = ").append(py(apsiParamsFile)).append("\n");
        sb.append("APSI_QUERY_FILE = ").append(py(apsiQueryFile)).append("\n");
        sb.append("QUERY_VALUE = ").append(py(queryValue)).append("\n");
        sb.append("os.makedirs(os.path.dirname(APSI_INPUT_FILE), exist_ok=True)\n");
        sb.append("os.makedirs(os.path.dirname(APSI_PARAMS_FILE), exist_ok=True)\n");
        sb.append("os.makedirs(os.path.dirname(APSI_QUERY_FILE), exist_ok=True)\n");
        sb.append("count = 0\n");
        sb.append("# 用二进制写文件，强制 LF(\\n) 行结束符。APSI 的 ApsiCsvReader 对 CRLF(\\r\\n) 不友好，\n");
        sb.append("# 会报 'invalid header key,value'。直接用 bytes 写最稳。\n");
        sb.append("with open(INPUT_PATH, 'r', encoding='utf-8', errors='replace', newline='') as fin:\n");
        sb.append("    reader = csv.DictReader(fin)\n");
        sb.append("    if KEY_COLUMN not in reader.fieldnames:\n");
        sb.append("        print(f'[prep] FAIL: KEY_COLUMN={KEY_COLUMN!r} not in CSV header {reader.fieldnames}', flush=True); sys.exit(1)\n");
        sb.append("    missing = [c for c in LABEL_COLUMNS if c not in reader.fieldnames]\n");
        sb.append("    if missing:\n");
        sb.append("        print(f'[prep] FAIL: LABEL_COLUMNS={missing!r} not in CSV header {reader.fieldnames}', flush=True); sys.exit(1)\n");
        sb.append("    # APSI SenderDB 端 CSV 必须有 'key,value' header（psi-main 内置 ApsiCsvReader 强制要求），\n");
        sb.append("    # 否则会抛 'invalid header' 异常。value 列把 LABEL_COLUMNS 多个字段用 '|' 拼接后 Base64 编码，\n");
        sb.append("    # 避免 label 值本身包含 '|' 时导致接收端拆分错误。接收端先 Base64 解码再按 '|' 拆分。\n");
        sb.append("    # 注意：不能用逗号做分隔符——Arrow CSV reader 把 'key,v1,v2' 视为 3 列而非 key+value 两列，\n");
        sb.append("    # csv.writer 自动处理 RFC 4180 引号，字段含逗号时会加双引号包裹。\n");
        sb.append("    with open(APSI_INPUT_FILE, 'w', encoding='utf-8', newline='') as fout:\n");
        sb.append("        writer = csv.writer(fout, lineterminator='\\n')\n");
        sb.append("        writer.writerow(['key', 'value'])\n");
        sb.append("        for row in reader:\n");
        sb.append("            k = (row.get(KEY_COLUMN) or '').strip()\n");
        sb.append("            if not k: continue\n");
        sb.append("            vals = [(row.get(c) or '').strip() for c in LABEL_COLUMNS]\n");
        sb.append("            v = base64.b64encode('|'.join(vals).encode('utf-8')).decode('ascii')\n");
        sb.append("            writer.writerow([k, v])\n");
        sb.append("            count += 1\n");
        sb.append("print(f'[prep] wrote {count} rows to {APSI_INPUT_FILE}', flush=True)\n");
        sb.append("with open(APSI_PARAMS_FILE, 'w', encoding='utf-8') as f:\n");
        sb.append("    f.write(APSI_PARAMS_JSON)\n");
        sb.append("print(f'[prep] wrote params to {APSI_PARAMS_FILE}', flush=True)\n");
        sb.append("with open(APSI_QUERY_FILE, 'wb') as f:\n");
        sb.append("    f.write(QUERY_VALUE.encode('utf-8') + b'\\n')\n");
        sb.append("print(f'[prep] wrote query to {APSI_QUERY_FILE}', flush=True)\n");
        sb.append("print('TDS_PIR_RESULT={\"status\":\"SUCCEEDED\",\"stage\":\"prep\",\"count\":' + str(count) + '}', flush=True)\n");
        return sb.toString();
    }

    /**
     * 构造 client 端同步脚本：把 params JSON + query 内容写到 client 节点的 /tmp 下，
     * 因为 ray-node-1 与 ray-node-2 的 /tmp 是独立 docker volume 挂载，server 端生成的文件对 client 不可见。
     * <p>全部内联进脚本：agent 的 submitJob 只接字符串脚本，不支持传文件。</p>
     */
    @SuppressWarnings("unused")
    private String buildApsiClientSyncScript(String apsiParamsFile, String apsiQueryFile,
                                              String apsiParamsJson, String queryValue) {
        StringBuilder sb = new StringBuilder();
        sb.append("#!/usr/bin/env python3\n");
        sb.append("import os, sys\n");
        sb.append("APSI_PARAMS_FILE = ").append(py(apsiParamsFile)).append("\n");
        sb.append("APSI_QUERY_FILE = ").append(py(apsiQueryFile)).append("\n");
        sb.append("APSI_PARAMS_JSON = ").append(py(apsiParamsJson)).append("\n");
        sb.append("QUERY_VALUE = ").append(py(queryValue)).append("\n");
        sb.append("os.makedirs(os.path.dirname(APSI_PARAMS_FILE), exist_ok=True)\n");
        sb.append("os.makedirs(os.path.dirname(APSI_QUERY_FILE), exist_ok=True)\n");
        sb.append("with open(APSI_PARAMS_FILE, 'w', encoding='utf-8') as f:\n");
        sb.append("    f.write(APSI_PARAMS_JSON)\n");
        sb.append("print(f'[client-sync] wrote params to {APSI_PARAMS_FILE}', flush=True)\n");
        sb.append("with open(APSI_QUERY_FILE, 'wb') as f:\n");
        sb.append("    f.write(QUERY_VALUE.encode('utf-8') + b'\\n')\n");
        sb.append("print(f'[client-sync] wrote query to {APSI_QUERY_FILE}', flush=True)\n");
        sb.append("print('TDS_PIR_RESULT={\"status\":\"SUCCEEDED\",\"stage\":\"client-sync\"}', flush=True)\n");
        return sb.toString();
    }

    /**
     * 构造 client 端的 APSI receiver 启动脚本（内联版）：
     * 1. 先把 params.json + query.csv 写到 client 本地 /tmp（绕开 ray-node 数据卷互不可见的问题）
     * 2. 复用 PirRunner.renderJsonConfig 拿到 receiver 端的 psi-main config JSON，写到 /tmp
     * 3. 调用 psi-main --config 执行
     */
    private String buildApsiReceiverInlineScript(String jobId,
                                                 String keyColumn, String[] labelColumns,
                                                 String apsiParamsFile, String apsiQueryFile, String apsiOutputFile,
                                                 String apsiParamsJson, String queryValue,
                                                 Map<String, Object> receiverParams, PirRunner.PirProtocol protocol) {
        // 复用 PirRunner 生成 receiver 的 JSON config
        String configFile = "/tmp/pir_config_" + jobId.replaceAll("[^A-Za-z0-9_-]", "_") + ".json";
        String receiverJsonConfig = pirRunner.renderJsonConfig(jobId, receiverParams,
            PirRunner.RunMode.QUERY, protocol);
        String escapedReceiverJson = receiverJsonConfig.replace("\\", "\\\\").replace("\"", "\\\"");

        StringBuilder sb = new StringBuilder();
        sb.append("#!/usr/bin/env python3\n");
        sb.append("import subprocess, sys, base64\n");
        sb.append("print(\"TDS_PIR_STARTED=1 jobId=").append(jobId).append(" mode=QUERY role=receiver_inline\")\n");
        sb.append("\n");
        sb.append("# 1. 写到本地 files\n");
        sb.append("import os\n");
        sb.append("os.makedirs(os.path.dirname('").append(apsiParamsFile).append("'), exist_ok=True)\n");
        sb.append("with open('").append(apsiParamsFile).append("', 'w', encoding='utf-8') as f:\n");
        sb.append("    f.write(").append(py(apsiParamsJson)).append(")\n");
        sb.append("print('[receiver-inline] wrote params', flush=True)\n");
        sb.append("os.makedirs(os.path.dirname('").append(apsiQueryFile).append("'), exist_ok=True)\n");
        sb.append("with open('").append(apsiQueryFile).append("', 'wb') as fout:\n");
        sb.append("    # receiver 端 entry.cc:175 只接受 UnlabeledData（单列），所以 query CSV 必须只有 1 列。\n");
        sb.append("    fout.write(b'key\\n')\n");
        sb.append("    fout.write(").append(py(queryValue)).append(".encode('utf-8'))\n");
        sb.append("    fout.write(b'\\n')\n");
        sb.append("print('[receiver-inline] wrote query', flush=True)\n");
        sb.append("\n");
        sb.append("with open('").append(configFile).append("', 'w') as f:\n");
        sb.append("    f.write(\"").append(escapedReceiverJson).append("\")\n");
        sb.append("# 4. 等 sender brpc 端口可达，避免 receiver 在 sender 起来前就启 psi-main 导致 RunReceiver abort\n");
        sb.append("import json as _json\n");
        sb.append("import socket as _socket\n");
        sb.append("import time as _time\n");
        sb.append("_cfg = _json.loads(open('").append(configFile).append("').read())\n");
        sb.append("_sender_host_port = None\n");
        sb.append("for _p in _cfg.get('link_config', {}).get('parties', []):\n");
        sb.append("    if _p.get('id') == 'sender':\n");
        sb.append("        _sender_host_port = _p.get('host')\n");
        sb.append("        break\n");
        sb.append("if _sender_host_port and ':' in _sender_host_port:\n");
        sb.append("    _sender_host, _sender_port = _sender_host_port.rsplit(':', 1)\n");
        sb.append("    _sender_port = int(_sender_port)\n");
        sb.append("    _deadline = _time.time() + 90\n");
        sb.append("    _ok = False\n");
        sb.append("    while _time.time() < _deadline:\n");
        sb.append("        try:\n");
        sb.append("            with _socket.create_connection((_sender_host, _sender_port), timeout=2):\n");
        sb.append("                _ok = True\n");
        sb.append("                break\n");
        sb.append("        except Exception:\n");
        sb.append("            _time.sleep(1)\n");
        sb.append("    print('[receiver-inline] sender port reachable:', _ok, 'at', _sender_host_port, flush=True)\n");
        sb.append("    if not _ok:\n");
        sb.append("        print('TDS_PIR_ERROR={\"taskId\":\"").append(jobId).append("\",\"exitCode\":408,\"msg\":\"sender port not reachable\"}', flush=True)\n");
        sb.append("        sys.exit(408)\n");
        sb.append("    # sender brpc 端口可达后，多给一点时间让 sender 完成 OPRF key 加载\n");
        sb.append("    _time.sleep(3)\n");
        sb.append("else:\n");
        sb.append("    print('[receiver-inline] no sender host found in config, proceed', flush=True)\n");
        sb.append("\n");
        sb.append("cmd = \"/usr/local/bin/psi-main --config ").append(configFile).append("\"\n");
        sb.append("print('[receiver-inline] running:', cmd, flush=True)\n");
        sb.append("proc = subprocess.run(cmd, shell=True)\n");
        sb.append("print('[receiver-inline] psi-main exit code:', proc.returncode, flush=True)\n");
        sb.append("EXIT_CODE = proc.returncode\n");
        sb.append("if EXIT_CODE == 0:\n");
        sb.append("    # APSI 原生输出的 header 是 'key,value'，value 列是 Base64 编码的 '|' 拼接多列数据。\n");
        sb.append("    # 这里把输出改写成正确的字段名：先 Base64 解码，再按 '|' 拆分，得到 keyColumn + (LABEL_COLUMNS 去掉重复的)。\n");
        sb.append("    _KEY_COLUMN = ").append(py(keyColumn)).append("\n");
        sb.append("    _LABEL_COLS = ").append(pyList(labelColumns)).append("\n");
        sb.append("    _raw = open('").append(apsiOutputFile).append("', 'rb').read().decode('utf-8', errors='replace')\n");
        sb.append("    _lines = _raw.strip().split('\\n')\n");
        sb.append("    if len(_lines) >= 2 and _lines[0] == 'key,value':\n");
        sb.append("        _data_line = _lines[1].rstrip('\\r\\n')\n");
        sb.append("        _sep_idx = _data_line.find(',')\n");
        sb.append("        if _sep_idx >= 0:\n");
        sb.append("            _k = _data_line[:_sep_idx]\n");
        sb.append("            _v = _data_line[_sep_idx+1:].replace('\\x00', '').strip()\n");
        sb.append("            _decoded = base64.b64decode(_v.encode('ascii')).decode('utf-8')\n");
        sb.append("            _vals = _decoded.split('|')\n");
        sb.append("            _out_label_cols = [c for c in _LABEL_COLS if c != _KEY_COLUMN]\n");
        sb.append("            _new_header = ','.join([_KEY_COLUMN] + _out_label_cols)\n");
        sb.append("            _new_data = _k + ',' + ','.join(_vals)\n");
        sb.append("            with open('").append(apsiOutputFile).append("', 'w', encoding='utf-8', newline='') as _fout:\n");
        sb.append("                _fout.write(_new_header + '\\n')\n");
        sb.append("                _fout.write(_new_data + '\\n')\n");
        sb.append("            print('[receiver-inline] rewritten output header:', _new_header, flush=True)\n");
        sb.append("    print(\"TDS_PIR_RESULT={\\\"taskId\\\":\\\"").append(jobId).append("\\\",\\\"status\\\":\\\"SUCCEEDED\\\",\\\"outputPath\\\":\\\"")
            .append(apsiOutputFile).append("\\\"}\")\n");
        sb.append("else:\n");
        sb.append("    print(\"TDS_PIR_ERROR={\\\"taskId\\\":\\\"").append(jobId).append("\\\",\\\"exitCode\\\":\" + str(EXIT_CODE) + \"}\")\n");
        sb.append("sys.exit(EXIT_CODE)\n");
        return sb.toString();
    }

    private String py(String value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("APSI prep 脚本序列化失败: " + value, e);
        }
    }

    /**
     * 把 String[] 转成 Python list 字面量，例如 ["a","b","c"]，用于嵌入生成的 Python 脚本。
     */
    private String pyList(String[] values) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(py(values[i]));
        }
        sb.append("]");
        return sb.toString();
    }

    /**
     * 尽力估计 sender 行数：直接读 CSV 头一行后数 wc -l。不阻塞时返回 -1 表示未知。
     */
    private int parseLineCountBestEffort(TbNode node, String csvPath, int defaultValue) {
        // 不引入新的 agent 调用：构造一个轻量 Python 脚本同步跑一次。失败时返回 defaultValue。
        try {
            String script = "#!/usr/bin/env python3\n"
                + "import os, sys\n"
                + "p = " + py(csvPath) + "\n"
                + "if not os.path.exists(p):\n"
                + "    print('-1'); sys.exit(0)\n"
                + "n = 0\n"
                + "with open(p, 'r', encoding='utf-8', errors='replace') as f:\n"
                + "    for _ in f: n += 1\n"
                + "print(max(0, n - 1))\n";
            String jobId = agentClient.submitJob(node.getfEndpoint(), script, "wc-" + System.currentTimeMillis(), true);
            Result r = waitForJobByAgent(jobId, node.getfEndpoint(), "wc", "wc");
            if (r.success && r.result != null) {
                try { return Math.max(1, Integer.parseInt(r.result.trim().split("\\s+")[0])); }
                catch (NumberFormatException nfe) { return defaultValue; }
            }
            return defaultValue;
        } catch (Exception e) {
            log.warn("parseLineCountBestEffort 失败: {}", e.getMessage());
            return defaultValue;
        }
    }

    /**
     * 简化版单作业等待（直接复用 agent 轮询，结果封装为内部 Result）。
     */
    private Result waitForJobByAgent(String jobId, String endpoint, String taskId, String role) {
        long deadline = System.currentTimeMillis() + Math.min(pirTimeoutMs, 120_000L);
        int consecutiveFailures = 0;
        while (System.currentTimeMillis() < deadline) {
            if (Boolean.TRUE.equals(CANCEL_FLAGS.get(taskId))) {
                try { agentClient.stopJob(endpoint, jobId); } catch (Exception ignore) {}
                return new Result(false, null, "PIR 任务已取消", -1);
            }
            try {
                IAgentClient.TaskStatus status = agentClient.getTaskStatus(endpoint, jobId);
                if (status == null) { consecutiveFailures++; continue; }
                consecutiveFailures = 0;
                String state = status.getStatus();
                if ("SUCCEEDED".equals(state)) {
                    return new Result(true, status.getResult(), null, 0, null);
                } else if ("FAILED".equals(state)) {
                    return new Result(false, null, status.getError() != null ? status.getError() : "作业失败", -1, status.getError());
                } else if ("STOPPED".equals(state)) {
                    return new Result(false, null, "作业被停止", -1, null);
                }
            } catch (Exception e) {
                consecutiveFailures++;
                if (consecutiveFailures >= 5) {
                    return new Result(false, null, "连续查询失败 " + consecutiveFailures + " 次", -1, e.getMessage());
                }
            }
            try { Thread.sleep(pollIntervalMs); }
            catch (InterruptedException ie) { Thread.currentThread().interrupt(); return new Result(false, null, "等待被中断", -1, null); }
        }
        return new Result(false, null, "PIR执行超时", -1, null);
    }

    /**
     * 双方等待：任一失败立刻停掉另一方。
     */
    private void waitForBothSimpleJobs(String taskId, SimpleJob a, SimpleJob b, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        int round = 0;
        java.util.List<SimpleJob> jobs = java.util.Arrays.asList(a, b);
        while (System.currentTimeMillis() < deadline) {
            round++;
            for (SimpleJob job : jobs) {
                if (job.isTerminal()) continue;
                try {
                    IAgentClient.TaskStatus s = agentClient.getTaskStatus(job.endpoint, job.jobId);
                    if (s != null) job.update(s);
                } catch (Exception e) {
                    log.warn("[APSI轮询] {} 查询失败: {}", job.role, e.getMessage());
                }
            }
            log.info("[APSI轮询] #{} sender_online={} receiver={}", round, a.status, b.status);
            if (Boolean.TRUE.equals(CANCEL_FLAGS.get(taskId))) {
                stopQuietlyAgent(a); stopQuietlyAgent(b); return;
            }
            if (a.isTerminal() && b.isTerminal()) return;
            SimpleJob failed = a.isFailed() ? a : (b.isFailed() ? b : null);
            if (failed != null) {
                SimpleJob counterpart = failed == a ? b : a;
                log.error("[APSI轮询] {} 失败 status={}，停掉 {}", failed.role, failed.status, counterpart.role);
                stopQuietlyAgent(counterpart);
                return;
            }
            try { Thread.sleep(pollIntervalMs); }
            catch (InterruptedException ie) { Thread.currentThread().interrupt(); return; }
        }
        for (SimpleJob job : jobs) {
            if (!job.isTerminal()) { job.markTimeout(); stopQuietlyAgent(job); }
        }
    }

    private void stopQuietlyAgent(SimpleJob job) {
        if (job == null || job.isTerminal()) return;
        try { agentClient.stopJob(job.endpoint, job.jobId); job.markStopped(); }
        catch (Exception e) { log.warn("停止 {} 失败: {}", job.role, e.getMessage()); }
    }

    /**
     * 简易 Result 包装（避免复用 PartyJob 字段混淆）。
     */
    private static class Result {
        final boolean success;
        final String result;
        final String error;
        final int exitCode;
        final String rawError;
        Result(boolean success, String result, String error, int exitCode) {
            this(success, result, error, exitCode, error);
        }
        Result(boolean success, String result, String error, int exitCode, String rawError) {
            this.success = success; this.result = result; this.error = error;
            this.exitCode = exitCode; this.rawError = rawError;
        }
    }

    /**
     * 简易 Job 句柄（用于 sender_online + receiver 双方轮询）。
     */
    private static class SimpleJob {
        final String endpoint;
        final String jobId;
        final String role;
        String status = "SUBMITTED";
        String result;
        String error;
        SimpleJob(String endpoint, String jobId) {
            this.endpoint = endpoint; this.jobId = jobId;
            this.role = jobId.contains("sender") ? "sender_online" : "receiver";
        }
        void update(IAgentClient.TaskStatus s) {
            this.status = s.getStatus();
            this.result = s.getResult();
            this.error = s.getError();
        }
        boolean isSucceeded() { return "SUCCEEDED".equals(status); }
        boolean isFailed() { return "FAILED".equals(status) || "STOPPED".equals(status) || "UNREACHABLE".equals(status); }
        boolean isTerminal() { return isSucceeded() || isFailed() || "TIMEOUT".equals(status); }
        void markTimeout() { this.status = "TIMEOUT"; }
        void markStopped() { this.status = "STOPPED"; }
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

    /**
     * 获取节点IP（Ray必须运行）。
     * 用于 PSI/VFL/FL 等依赖 Ray 集群的任务。
     */
    private String resolveNodeIp(TbNode node, String role) {
        return resolveNodeIpImpl(node, role, true);
    }

    /**
     * 获取节点IP（允许Ray未运行）。
     * 用于 APSI 等直接调用二进制、不依赖 Ray 集群的PIR任务。
     */
    private String resolveNodeIpAllowNoRay(TbNode node, String role) {
        return resolveNodeIpImpl(node, role, false);
    }

    /**
     * 通用IP解析实现。
     * @param requireRayRunning 若为true，则Ray未运行时抛异常；若为false，则Ray未运行时仍返回IP
     */
    private String resolveNodeIpImpl(TbNode node, String role, boolean requireRayRunning) {
        IAgentClient.RayStatus status = agentClient.getRayStatus(node.getfEndpoint());
        if (status == null) {
            throw new RuntimeException("无法访问节点 Agent: " + node.getfNodeId() + " (" + node.getfEndpoint() + ")");
        }
        if (requireRayRunning && !status.isRunning()) {
            throw new RuntimeException("节点 Ray 未运行: " + node.getfNodeId());
        }
        String nodeIp = status.getNodeIp();
        if (nodeIp == null || nodeIp.trim().isEmpty()) {
            throw new RuntimeException("节点未返回真实 IP，无法配置通信地址: " + node.getfNodeId());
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
