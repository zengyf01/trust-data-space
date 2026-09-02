package com.tds.dos.service.msp.executor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tds.dos.common.enums.TaskStatus;
import com.tds.dos.common.enums.TaskType;
import com.tds.dos.dal.msp.entity.TbNode;
import com.tds.dos.dal.msp.entity.TbTask;
import com.tds.dos.dal.msp.mapper.TbTaskMapper;
import com.tds.dos.service.msp.node.INodeService;
import com.tds.dos.service.privacycompute.code.CodeGeneratorFactory;
import com.tds.dos.service.privacycompute.code.FlCodeGenerator;
import com.tds.dos.service.privacycompute.code.ICodeGenerator;
import com.tds.dos.service.ray.IAgentClient;
import com.tds.dos.service.ray.IRayClusterService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 横向联邦学习任务执行器
 * <p>
 * SecretFlow PRODUCTION 模式（ray_mode=False）执行横向联邦学习。
 * 各方拥有相同的特征，不同的样本数据。
 */
@Slf4j
@Component
public class FlTaskExecutor extends AbstractTaskExecutor {

    @Autowired
    private IAgentClient agentClient;

    @Autowired
    private CodeGeneratorFactory codeGeneratorFactory;

    @Autowired
    private TbTaskMapper taskMapper;

    @Autowired
    private INodeService nodeService;

    @Autowired
    private IRayClusterService rayClusterService;

    @Value("${privacy-compute.fl.timeout-ms:600000}")
    private long flTimeoutMs;

    @Value("${privacy-compute.fl.poll-interval-ms:5000}")
    private long pollIntervalMs;

    /** 跨域通信端口基数 */
    private static final int CROSS_SILO_PORT_BASE = 30000;
    /** SPU通信端口基数，必须与跨域端口错开 */
    private static final int SPU_PORT_BASE = 32000;
    private static final int PORT_SLOT_COUNT = 1000;

    private static final String STATUS_SUCCEEDED = "SUCCEEDED";
    private static final String STATUS_FAILED = "FAILED";
    private static final String STATUS_STOPPED = "STOPPED";
    private static final String STATUS_TIMEOUT = "TIMEOUT";
    private static final String STATUS_UNREACHABLE = "UNREACHABLE";

    /** 连续查询失败超过该次数判定为基础设施故障 */
    private static final int MAX_CONSECUTIVE_POLL_FAILURES = 5;

    /** 任务执行期间写入 f_execution_log 的运行态标记前缀。cancel() 据此定位两方作业。 */
    private static final String FL_RUNNING_STATE_PREFIX = "__FL_RUNNING__=";

    /**
     * 同一对节点同时只允许一个 FL 任务：端口按 taskId 派生仍可能碰撞，
     * 且 releaseCluster 会停掉 worker，并发任务会互相打断。
     */
    private static final Set<String> RUNNING_NODE_PAIRS = ConcurrentHashMap.newKeySet();

    /** 外部 cancel 触发的取消标志 */
    private static final ConcurrentMap<String, Boolean> CANCEL_FLAGS = new ConcurrentHashMap<>();

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    protected String doExecute(String taskId, TbTask task, Map<String, String> params) throws Exception {
        log.info("===========================================");
        log.info("== FL任务执行开始 taskId={}", taskId);
        log.info("===========================================");

        // 解析参与节点
        String partyANodeId = params.get("partyANodeId");
        String partyBNodeId = params.get("partyBNodeId");

        if (partyANodeId == null || partyBNodeId == null) {
            throw new RuntimeException("FL任务参数缺失: partyANodeId 或 partyBNodeId");
        }

        TbNode nodeA = requireNode(partyANodeId);
        TbNode nodeB = requireNode(partyBNodeId);

        if (partyANodeId.equals(partyBNodeId)) {
            throw new RuntimeException("FL 两方不能是同一个节点: " + partyANodeId);
        }

        String pairKey = nodePairKey(partyANodeId, partyBNodeId);
        if (!RUNNING_NODE_PAIRS.add(pairKey)) {
            throw new RuntimeException("节点对 " + pairKey + " 上已有 FL 任务在执行，请等待其完成后重试");
        }

        String clusterId = null;
        PartyJob aliceJob = null;
        PartyJob bobJob = null;

        try {
            // 创建 Ray 集群
            log.info("【阶段1】创建Ray集群, partyA={}, partyB={}", partyANodeId, partyBNodeId);
            logStage(taskId, "cluster", "正在创建 Ray 集群: partyA=" + partyANodeId + ", partyB=" + partyBNodeId);
            clusterId = rayClusterService.createCluster("fl-" + taskId, List.of(partyANodeId, partyBNodeId));
            String rayHeadUrl = rayClusterService.getHeadAddress(clusterId);
            log.info("【阶段1】Ray集群已创建, clusterId={}, headUrl={}", clusterId, rayHeadUrl);
            logStage(taskId, "cluster", "Ray 集群已创建，clusterId=" + clusterId + ", headUrl=" + rayHeadUrl);

            // 获取节点 IP
            String nodeAIp = resolveNodeIp(nodeA);
            String nodeBIp = resolveNodeIp(nodeB);
            int crossSiloPort = derivePort(taskId, CROSS_SILO_PORT_BASE);
            int spuPort = derivePort(taskId, SPU_PORT_BASE);
            log.info("【阶段2】节点地址: partyA={}, partyB={}, 端口={}", nodeAIp, nodeBIp, crossSiloPort);
            logStage(taskId, "code", "节点地址解析完成: partyA=" + nodeAIp + ", partyB=" + nodeBIp
                + ", 跨域端口=" + crossSiloPort + ", SPU端口=" + spuPort);

            // 生成代码
            ICodeGenerator codeGenerator = codeGeneratorFactory.getGenerator("FL");
            Map<String, Object> baseParams = buildCodeParams(params, nodeAIp, nodeBIp, crossSiloPort, spuPort);

            String aliceCode = generateFor(codeGenerator, taskId, baseParams, FlCodeGenerator.PARTY_ALICE);
            String bobCode = generateFor(codeGenerator, taskId, baseParams, FlCodeGenerator.PARTY_BOB);
            saveAuditCode(taskId, aliceCode);
            log.info("【阶段3】双方脚本已生成, alice={} 字符, bob={} 字符", aliceCode.length(), bobCode.length());
            logStage(taskId, "code", "双方脚本已生成: alice=" + aliceCode.length() + " 字符, bob=" + bobCode.length() + " 字符");

            // 连续提交，不 sleep：sf.init 的 enable_waiting_for_other_parties_ready 默认为 True
            bobJob = submitTo(nodeB, FlCodeGenerator.PARTY_BOB, bobCode, taskId);
            try {
                aliceJob = submitTo(nodeA, FlCodeGenerator.PARTY_ALICE, aliceCode, taskId);
            } catch (Exception e) {
                log.error("【阶段4】alice 提交失败，停止已提交的 bob 作业");
                logStage(taskId, "submit", "error", "alice 提交失败，已停止 bob 作业: " + e.getMessage());
                stopQuietly(bobJob);
                throw e;
            }
            log.info("【阶段4】双方作业已提交, aliceJobId={}, bobJobId={}", aliceJob.jobId, bobJob.jobId);
            logStage(taskId, "submit", "双方作业已提交: aliceJobId=" + aliceJob.jobId + ", bobJobId=" + bobJob.jobId);

            // 持久化运行态到 f_execution_log，cancel() 与服务重启后能定位两方作业并停掉
            persistRunningState(taskId, aliceJob, bobJob, clusterId);

            // 轮询等待
            logStage(taskId, "execute", "进入轮询等待阶段");
            waitForBothParties(taskId, aliceJob, bobJob);

            // 构建结果
            String result = buildResult(taskId, rayHeadUrl, clusterId, aliceJob, bobJob);
            try {
                Map<String, Object> resultMap = objectMapper.readValue(result, Map.class);
                logStage(taskId, "execute", "FL 训练完成，结果已生成");
            } catch (Exception parseEx) {
                logStage(taskId, "execute", "FL 训练完成");
            }
            return result;

        } finally {
            stopQuietly(aliceJob);
            stopQuietly(bobJob);
            releaseClusterQuietly(clusterId);
            RUNNING_NODE_PAIRS.remove(pairKey);
            CANCEL_FLAGS.remove(taskId);
            log.info("== FL任务执行结束 taskId={}", taskId);
            logStage(taskId, "download", "已释放 Ray 集群 (" + clusterId + ") 和双方作业资源");
        }
    }

    private Map<String, Object> buildCodeParams(Map<String, String> params, String nodeAIp, String nodeBIp,
                                            int crossSiloPort, int spuPort) {
        Map<String, Object> codeParams = new LinkedHashMap<>();
        codeParams.put(FlCodeGenerator.PARAM_PARTY_A_DATA_PATH, params.get("partyADataPath"));
        codeParams.put(FlCodeGenerator.PARAM_PARTY_B_DATA_PATH, params.get("partyBDataPath"));
        codeParams.put(FlCodeGenerator.PARAM_LABEL_COLUMN, params.get("labelColumn"));
        codeParams.put(FlCodeGenerator.PARAM_FEATURE_COLUMNS, params.get("featureColumns"));
        codeParams.put(FlCodeGenerator.PARAM_MODEL_TYPE, params.getOrDefault("modelType", "LR"));
        codeParams.put(FlCodeGenerator.PARAM_DELIVERY_MODE, params.getOrDefault("deliveryMode", "AGGREGATOR_ONLY"));
        codeParams.put(FlCodeGenerator.PARAM_EPOCHS, params.getOrDefault("epochs", "10"));
        codeParams.put(FlCodeGenerator.PARAM_BATCH_SIZE, params.getOrDefault("batchSize", "32"));
        codeParams.put(FlCodeGenerator.PARAM_LEARNING_RATE, params.getOrDefault("learningRate", "0.01"));
        codeParams.put(FlCodeGenerator.PARAM_PARTY_A_CROSS_SILO_ADDRESS, nodeAIp + ":" + crossSiloPort);
        codeParams.put(FlCodeGenerator.PARAM_PARTY_B_CROSS_SILO_ADDRESS, nodeBIp + ":" + crossSiloPort);
        codeParams.put(FlCodeGenerator.PARAM_PARTY_A_SPU_ADDRESS, nodeAIp + ":" + spuPort);
        codeParams.put(FlCodeGenerator.PARAM_PARTY_B_SPU_ADDRESS, nodeBIp + ":" + spuPort);
        return codeParams;
    }

    /**
     * 双方轮询。成功条件严格为双方都 SUCCEEDED；任一方失败立即停止另一方，不再空等。
     */
    private void waitForBothParties(String taskId, PartyJob aliceJob, PartyJob bobJob) {
        long deadline = System.currentTimeMillis() + flTimeoutMs;
        List<PartyJob> jobs = Arrays.asList(aliceJob, bobJob);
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
                    log.warn("[FL轮询] 查询 {} 作业状态异常: {}", job.party, e.getMessage());
                    job.recordPollFailure();
                }
                if (job.consecutivePollFailures >= MAX_CONSECUTIVE_POLL_FAILURES) {
                    log.error("[FL轮询] {} 节点连续 {} 次查询失败，判定为基础设施故障",
                        job.party, job.consecutivePollFailures);
                    job.markUnreachable();
                }
            }

            log.info("[FL轮询] #{} alice={}, bob={}", round, aliceJob.status, bobJob.status);

            if (Boolean.TRUE.equals(CANCEL_FLAGS.get(taskId))) {
                log.warn("[FL轮询] 检测到外部 cancel 标志，退出等待并停止双方作业");
                stopQuietly(aliceJob);
                stopQuietly(bobJob);
                return;
            }

            if (aliceJob.isTerminal() && bobJob.isTerminal()) {
                return;
            }
            // 一方失败，立即停另一方
            PartyJob failed = aliceJob.isFailed() ? aliceJob : (bobJob.isFailed() ? bobJob : null);
            if (failed != null) {
                PartyJob counterpart = failed == aliceJob ? bobJob : aliceJob;
                log.error("[FL轮询] {} 作业失败({})，立即停止 {} 作业", failed.party, failed.status, counterpart.party);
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
                log.warn("[FL轮询] {} 作业等待超时({}ms)", job.party, flTimeoutMs);
                job.markTimeout();
                stopQuietly(job);
            }
        }
    }

    private PartyJob submitTo(TbNode node, String party, String code, String taskId) {
        String jobId = agentClient.submitJob(node.getfEndpoint(), code, taskId + "-" + party);
        return new PartyJob(party, node.getfNodeId(), node.getfEndpoint(), jobId);
    }

    private String buildResult(String taskId, String rayHeadUrl, String clusterId,
                               PartyJob aliceJob, PartyJob bobJob) throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("task_id", taskId);
        result.put("ray_head_url", rayHeadUrl);
        result.put("ray_cluster_id", clusterId);

        Map<String, Object> jobs = new LinkedHashMap<>();
        jobs.put(FlCodeGenerator.PARTY_ALICE, aliceJob.toMap());
        jobs.put(FlCodeGenerator.PARTY_BOB, bobJob.toMap());
        result.put("jobs", jobs);

        if (!aliceJob.isSucceeded() || !bobJob.isSucceeded()) {
            if (Boolean.TRUE.equals(CANCEL_FLAGS.get(taskId))) {
                PartyJob stopped = aliceJob.isSucceeded() ? bobJob : aliceJob;
                result.put("status", "cancelled");
                result.put("failed_party", stopped.party);
                result.put("message", "FL任务已取消（" + stopped.party + " 状态=" + stopped.status + "）");
                log.warn("FL任务已取消, taskId={}, 停止方={}, 状态={}", taskId, stopped.party, stopped.status);
                return objectMapper.writeValueAsString(result);
            }
            PartyJob failed = aliceJob.isSucceeded() ? bobJob : aliceJob;
            result.put("status", "error");
            result.put("failed_party", failed.party);
            result.put("message", "FL任务执行失败: " + failed.party + " 状态=" + failed.status
                + (failed.error != null ? ", " + tail(failed.error, 1000) : ""));
            log.error("FL任务失败, taskId={}, 失败方={}, 状态={}", taskId, failed.party, failed.status);
            return objectMapper.writeValueAsString(result);
        }

        // 双方 SUCCEEDED 时要求 stdout 末尾必须打印 TDS_FL_RESULT= 摘要，否则视为失败
        Map<String, Object> aliceSummary = parseSummary(aliceJob.result);
        Map<String, Object> bobSummary = parseSummary(bobJob.result);
        if (aliceSummary == null || bobSummary == null) {
            result.put("status", "error");
            result.put("message", "FL任务执行失败: 双方进程退出码为0但未解析到结果摘要("
                + FlCodeGenerator.RESULT_PREFIX + ")");
            log.error("FL任务缺少结果摘要, taskId={}, alice摘要={}, bob摘要={}",
                taskId, aliceSummary != null, bobSummary != null);
            return objectMapper.writeValueAsString(result);
        }

        // 显式写终态 f_status（成功路径），避免依赖 TaskServiceImpl 在异步解析 result JSON 之后再回写状态
        markTaskStatus(taskId, TaskStatus.COMPLETED.getCode());

        result.put("status", "ok");
        result.put("deliveryMode", aliceSummary.get("deliveryMode"));
        result.put("party_alice", aliceSummary);
        result.put("party_bob", bobSummary);
        result.put("message", "FL任务执行成功");

        log.info("FL任务执行成功, taskId={}", taskId);
        return objectMapper.writeValueAsString(result);
    }

    private Map<String, Object> parseSummary(String stdout) {
        if (stdout == null || stdout.isEmpty()) {
            return null;
        }
        int index = stdout.lastIndexOf(FlCodeGenerator.RESULT_PREFIX);
        if (index < 0) {
            return null;
        }
        int start = index + FlCodeGenerator.RESULT_PREFIX.length();
        int end = stdout.indexOf('\n', start);
        String json = (end < 0 ? stdout.substring(start) : stdout.substring(start, end)).trim();
        try {
            return objectMapper.readValue(json, Map.class);
        } catch (Exception e) {
            log.warn("解析FL结果摘要失败: {}", e.getMessage());
            return null;
        }
    }

    private TbNode requireNode(String nodeId) {
        TbNode node = nodeService.getNode(nodeId);
        if (node == null) {
            throw new RuntimeException("节点未找到: " + nodeId);
        }
        if (node.getfEndpoint() == null || node.getfEndpoint().isEmpty()) {
            throw new RuntimeException("节点未注册Agent地址: " + nodeId);
        }
        return node;
    }

    private String resolveNodeIp(TbNode node) {
        IAgentClient.RayStatus status = agentClient.getRayStatus(node.getfEndpoint());
        if (status == null) {
            throw new RuntimeException("无法访问节点Agent: " + node.getfNodeId());
        }
        if (!status.isRunning()) {
            throw new RuntimeException("节点Ray未运行: " + node.getfNodeId());
        }
        String nodeIp = status.getNodeIp();
        if (nodeIp == null || nodeIp.trim().isEmpty()) {
            throw new RuntimeException("节点未返回真实IP: " + node.getfNodeId());
        }
        return nodeIp.trim();
    }

    private int derivePort(String taskId, int base) {
        return base + Math.floorMod(taskId.hashCode(), PORT_SLOT_COUNT);
    }

    private String generateFor(ICodeGenerator generator, String taskId,
                            Map<String, Object> baseParams, String selfParty) {
        Map<String, Object> partyParams = new LinkedHashMap<>(baseParams);
        partyParams.put(FlCodeGenerator.PARAM_SELF_PARTY, selfParty);
        String code = generator.generateCode(taskId, partyParams);
        if (code == null || code.isEmpty()) {
            throw new RuntimeException("生成的FL脚本为空, selfParty=" + selfParty);
        }
        return code;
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
     * 显式写终态 f_status。失败/成功路径上调用，避免依赖 TaskServiceImpl
     * 在异步解析 result JSON 之后再回写状态（期间 f_status 会长时间停留在 RUNNING）。
     * 重复写入（与 TaskServiceImpl 兜底逻辑撞车）由 "状态一致则跳过" 短路。
     */
    private void markTaskStatus(String taskId, int statusCode) {
        try {
            TbTask t = taskMapper.selectById(taskId);
            if (t != null && !Integer.valueOf(statusCode).equals(t.getfStatus())) {
                t.setfStatus(statusCode);
                t.setfUpdateTime(LocalDateTime.now());
                taskMapper.updateById(t);
                log.info("FL任务 {} 状态已更新为 {}", taskId, statusCode);
            }
        } catch (Exception ex) {
            log.warn("更新 FL 任务 {} 状态为 {} 失败: {}", taskId, statusCode, ex.getMessage());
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
            log.info("Ray集群已释放, clusterId={}", clusterId);
        } catch (Exception e) {
            log.warn("释放Ray集群失败, clusterId={}: {}", clusterId, e.getMessage());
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

    private void persistRunningState(String taskId, PartyJob aliceJob, PartyJob bobJob, String clusterId) {
        try {
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("alice", partyToMap(aliceJob));
            state.put("bob", partyToMap(bobJob));
            state.put("clusterId", clusterId);
            String marker = FL_RUNNING_STATE_PREFIX + objectMapper.writeValueAsString(state);
            TbTask task = taskMapper.selectById(taskId);
            if (task != null) {
                String existing = task.getfExecutionLog();
                String updated = existing == null || existing.isEmpty() ? marker : existing + "\n" + marker;
                task.setfExecutionLog(updated);
                task.setfUpdateTime(LocalDateTime.now());
                taskMapper.updateById(task);
            }
        } catch (Exception e) {
            log.warn("持久化 FL 运行态失败（cancel 能力会受影响）: {}", e.getMessage());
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

    private FlRunningState parseRunningState(String executionLog) {
        if (executionLog == null || executionLog.isEmpty()) {
            return null;
        }
        int idx = executionLog.lastIndexOf(FL_RUNNING_STATE_PREFIX);
        if (idx < 0) {
            return null;
        }
        int start = idx + FL_RUNNING_STATE_PREFIX.length();
        int end = executionLog.indexOf('\n', start);
        String json = end < 0 ? executionLog.substring(start) : executionLog.substring(start, end);
        try {
            Map<String, Object> m = objectMapper.readValue(json, Map.class);
            FlRunningState state = new FlRunningState();
            state.clusterId = (String) m.get("clusterId");
            state.alice = parseParty((Map<String, Object>) m.get("alice"));
            state.bob = parseParty((Map<String, Object>) m.get("bob"));
            return state;
        } catch (Exception e) {
            log.warn("解析 FL 运行态失败: {}", e.getMessage());
            return null;
        }
    }

    private FlRunningState.Party parseParty(Map<String, Object> m) {
        if (m == null) {
            return null;
        }
        FlRunningState.Party p = new FlRunningState.Party();
        p.party = (String) m.get("party");
        p.nodeId = (String) m.get("nodeId");
        p.jobId = (String) m.get("jobId");
        p.agentEndpoint = (String) m.get("agentEndpoint");
        return p;
    }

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
            return STATUS_FAILED.equals(status) || STATUS_STOPPED.equals(status)
                || STATUS_UNREACHABLE.equals(status);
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

    /**
     * 任务运行态（由 doExecute 写入 f_execution_log，cancel 时读取）。
     */
    private static class FlRunningState {
        Party alice;
        Party bob;
        String clusterId;

        static class Party {
            String party;
            String nodeId;
            String jobId;
            String agentEndpoint;
        }
    }

    @Override
    public TaskType getTaskType() {
        return TaskType.HORIZONTAL_FL;
    }

    @Override
    public boolean cancel(String taskId) {
        CANCEL_FLAGS.put(taskId, Boolean.TRUE);
        log.info("FL任务取消标志已设置: {}", taskId);

        TbTask task = taskMapper.selectById(taskId);
        if (task == null) {
            log.warn("cancel FL 任务 {} 时未找到任务", taskId);
            return false;
        }
        FlRunningState state = parseRunningState(task.getfExecutionLog());
        if (state == null) {
            return true;
        }

        boolean anyStopped = false;
        for (FlRunningState.Party p : new FlRunningState.Party[]{state.alice, state.bob}) {
            if (p == null || p.jobId == null || p.agentEndpoint == null) {
                continue;
            }
            try {
                boolean ok = agentClient.stopJob(p.agentEndpoint, p.jobId);
                log.info("FL cancel: 通知 agent 停止 {} (jobId={}), agent 响应={}", p.party, p.jobId, ok);
                if (ok) {
                    anyStopped = true;
                }
            } catch (Exception e) {
                log.warn("FL cancel: stop {} (jobId={}) 失败: {}", p.party, p.jobId, e.getMessage());
            }
        }
        if (state.clusterId != null) {
            releaseClusterQuietly(state.clusterId);
        }
        return anyStopped;
    }

    @Override
    public TaskStatus queryStatus(String taskId) {
        return null;
    }
}
