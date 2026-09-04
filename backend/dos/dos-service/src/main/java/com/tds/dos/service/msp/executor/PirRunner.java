package com.tds.dos.service.msp.executor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tds.dos.service.privacycompute.code.PirCodeGenerator;
import com.tds.dos.service.ray.IAgentClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.FileWriter;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * PIR C++ 二进制执行器
 * <p>
 * 通过 Agent 在节点上直接执行 /usr/local/bin/psi-main（DIRECT 模式）。
 * 节点镜像需内置 psi-main 二进制（通过 Dockerfile COPY --from=... 实现）。
 * <p>
 * 使用方式：
 * <pre>
 * // Setup：服务端 bob 执行
 * PirRunner.Result setupResult = pirRunner.run(
 *     nodeAgentEndpoint, setupJobId, setupJsonConfig, PirRunner.RunMode.SETUP, PirRunner.PirProtocol.SealPIR
 * );
 *
 * // Query：客户端 alice 执行
 * PirRunner.Result queryResult = pirRunner.run(
 *     clientAgentEndpoint, queryJobId, queryJsonConfig, PirRunner.RunMode.QUERY, PirRunner.PirProtocol.SealPIR
 * );
 * </pre>
 */
@Slf4j
@Component
public class PirRunner {

    /** C++ 二进制路径（节点内置） */
    public static final String BINARY_PATH = "/usr/local/bin/psi-main";

    /** 外部 cancel 触发的取消标志 */
    private static final ConcurrentMap<String, Boolean> CANCEL_FLAGS = new ConcurrentHashMap<>();

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    private IAgentClient agentClient;

    @Autowired
    private PirCodeGenerator pirCodeGenerator;

    @Value("${privacy-compute.pir.docker-timeout-ms:540000}")
    private long pirTimeoutMs;

    /**
     * 运行阶段
     */
    public enum RunMode {
        SETUP,
        QUERY
    }

    /**
     * PIR 协议类型
     */
    public enum PirProtocol {
        SealPIR,
        APSI
    }

    /**
     * 提交作业到 Agent 后返回的句柄；用于 2PC 场景下分别提交 sender / receiver 后统一等待。
     */
    public static class SubmittedJob {
        private final String agentEndpoint;
        private final String jobId;
        private final String script;
        private final String configFile;
        public SubmittedJob(String agentEndpoint, String jobId, String script, String configFile) {
            this.agentEndpoint = agentEndpoint;
            this.jobId = jobId;
            this.script = script;
            this.configFile = configFile;
        }
        public String getAgentEndpoint() { return agentEndpoint; }
        public String getJobId() { return jobId; }
        public String getScript() { return script; }
        public String getConfigFile() { return configFile; }
    }

    /**
     * 执行结果
     */
    public static class Result {
        private final boolean success;
        private final String stdout;
        private final String stderr;
        private final int exitCode;
        private final String error;

        private Result(boolean success, String stdout, String stderr, int exitCode, String error) {
            this.success = success;
            this.stdout = stdout;
            this.stderr = stderr;
            this.exitCode = exitCode;
            this.error = error;
        }

        public static Result success(String stdout) {
            return new Result(true, stdout, null, 0, null);
        }

        public static Result failure(int exitCode, String stderr) {
            return new Result(false, null, stderr, exitCode, stderr);
        }

        public static Result error(String error) {
            return new Result(false, null, null, -1, error);
        }

        public boolean isSuccess() { return success; }
        public String getStdout() { return stdout; }
        public String getStderr() { return stderr; }
        public int getExitCode() { return exitCode; }
        public String getError() { return error; }

        /** 从 stdout 中解析 TDS_PIR_RESULT= 前缀的 JSON */
        public String parseResultJson() {
            if (stdout == null || stdout.isEmpty()) {
                return null;
            }
            int index = stdout.lastIndexOf("TDS_PIR_RESULT=");
            if (index < 0) {
                return null;
            }
            int start = index + "TDS_PIR_RESULT=".length();
            int end = stdout.indexOf('\n', start);
            return (end < 0 ? stdout.substring(start) : stdout.substring(start, end)).trim();
        }

        /** 从 stdout 中解析错误信息 */
        public String parseError() {
            String raw;
            if (stderr != null && !stderr.isEmpty()) {
                // 原样返回整个 stderr，但需要清除换行/控制字符，以免外层 JSON 序列化失败
                raw = stderr;
            } else if (stdout != null && !stdout.isEmpty()) {
                int index = stdout.lastIndexOf("TDS_PIR_ERROR=");
                if (index >= 0) {
                    int start = index + "TDS_PIR_ERROR=".length();
                    int end = stdout.indexOf('\n', start);
                    raw = (end < 0 ? stdout.substring(start) : stdout.substring(start, end)).trim();
                } else {
                    raw = error;
                }
            } else {
                raw = error;
            }
            return sanitizeErrorMessage(raw);
        }

        /**
         * 将错误字符串中可能干扰 JSON 序列化的字符（换行、回车、控制字符）过滤或转义，
         * 并截断过长内容，避免外层 ObjectMapper 写出非法 JSON。
         */
        private String sanitizeErrorMessage(String s) {
            if (s == null) {
                return "";
            }
            String cleaned = s
                .replace('\n', ' ')
                .replace('\r', ' ')
                .replace('\t', ' ');
            // 去掉 ASCII 控制字符（保留可打印字符）
            StringBuilder sb = new StringBuilder(cleaned.length());
            for (int i = 0; i < cleaned.length(); i++) {
                char c = cleaned.charAt(i);
                if (c >= 0x20 || c == ' ') {
                    sb.append(c);
                }
            }
            String result = sb.toString().trim();
            final int MAX = 1000;
            if (result.length() > MAX) {
                return result.substring(0, MAX) + "...[truncated]";
            }
            return result;
        }
    }

    /**
     * 在指定节点上执行 PIR 二进制
     *
     * @param agentEndpoint 节点 Agent 端点（如 http://192.168.1.100:8081）
     * @param jobId        作业 ID（用于日志追踪）
     * @param params       PIR 参数 Map
     * @param runMode      运行阶段（SETUP 或 QUERY）
     * @param pirProtocol  PIR 协议（SealPIR 或 APSI）
     * @return 执行结果
     */
    public Result run(String agentEndpoint, String jobId, java.util.Map<String, Object> params,
                      RunMode runMode, PirProtocol pirProtocol) {
        // psi-main 使用 JSON 格式的配置文件，通过 --config 参数指定
        String configFile = "/tmp/pir_config_" + jobId.replaceAll("[^A-Za-z0-9_-]", "_") + ".json";
        String jsonConfig = buildJsonConfig(jobId, params, runMode, pirProtocol);
        String command = String.format("%s --config %s", BINARY_PATH, configFile);

        log.info("[PIR] jobId={}, mode={}, protocol={}, cmd={}", jobId, runMode, pirProtocol, command);

        try {
            String script = buildRunnerScript(configFile, jsonConfig, command, jobId, runMode);
            String submittedJobId = agentClient.submitJob(agentEndpoint, script, jobId, true);
            Result result = waitForCompletion(agentEndpoint, submittedJobId, jobId);
            return result;
        } catch (Exception e) {
            log.error("[PIR] 执行失败 jobId={}: {}", jobId, e.getMessage());
            return Result.error("PIR 执行异常: " + e.getMessage());
        }
    }

    /**
     * 构造 PIR JSON 配置（与 {@link #run} 共用逻辑）。
     * <p>暴露出来供 PirTaskExecutor 在 2PC 流程中：分别提交 sender / receiver 时复用同一份配置构造逻辑。</p>
     */
    public String renderJsonConfig(String jobId, java.util.Map<String, Object> params,
                                   RunMode runMode, PirProtocol pirProtocol) {
        return buildJsonConfig(jobId, params, runMode, pirProtocol);
    }

    /**
     * 构造 PIR 执行的 Python 启动脚本（与 {@link #run} 共用逻辑）。
     * <p>脚本会先把 JSON 配置写到 configFile，再调用 psi-main。PirTaskExecutor 可直接把它喂给 agentClient.submitJob。</p>
     */
    public String buildScript(String jobId, java.util.Map<String, Object> params,
                              RunMode runMode, PirProtocol pirProtocol) {
        String configFile = "/tmp/pir_config_" + jobId.replaceAll("[^A-Za-z0-9_-]", "_") + ".json";
        String jsonConfig = buildJsonConfig(jobId, params, runMode, pirProtocol);
        String command = String.format("%s --config %s", BINARY_PATH, configFile);
        return buildRunnerScript(configFile, jsonConfig, command, jobId, runMode);
    }

    /**
     * 构建 JSON 格式的配置文件内容（紧凑格式，无缩进换行）
     *
     * 委托给 PirCodeGenerator.generateCode()：它已经按 psi-main 期望的嵌套结构
     * （顶层 protocol/self_party/run_mode + setup 子树 / query 子树）生成 JSON。
     * 之前本方法自己写扁平 JSON（顶层直接 data_path/key_column/...）已被 psi-main
     * 拒绝（实测报错：Launch config JSON string couldn't be parsed）。
     */
    private String buildJsonConfig(String jobId, java.util.Map<String, Object> params,
                                   RunMode runMode, PirProtocol pirProtocol) {
        // 把 PirRunner.RunMode 翻译成 PirCodeGenerator 期望的 phase 字符串
        String phase = runMode == RunMode.SETUP ? "setup" : "query";
        // PirRunner.PirProtocol → PirCodeGenerator pirType 字符串
        String pirType = pirProtocol == PirProtocol.SealPIR
            ? PirCodeGenerator.PROTOCOL_SEALPIR
            : PirCodeGenerator.PROTOCOL_APSI;

        // PirCodeGenerator 用 PARAM_PIR_TYPE / PARAM_PHASE / PARAM_SELF_PARTY 作为入参 key
        java.util.Map<String, Object> fullParams = new java.util.LinkedHashMap<>(params);
        fullParams.put(PirCodeGenerator.PARAM_PIR_TYPE, pirType);
        fullParams.put(PirCodeGenerator.PARAM_PHASE, phase);
        if (fullParams.get(PirCodeGenerator.PARAM_SELF_PARTY) == null && params.get("selfParty") != null) {
            fullParams.put(PirCodeGenerator.PARAM_SELF_PARTY, params.get("selfParty"));
        }
        // queryColumn 是 PirCodeGenerator 期望的别名；PirRunner 复用 keyColumn 作为查询列
        if (runMode == RunMode.QUERY
                && fullParams.get("queryColumn") == null
                && fullParams.get(PirCodeGenerator.PARAM_KEY_COLUMN) != null) {
            fullParams.put("queryColumn", fullParams.get(PirCodeGenerator.PARAM_KEY_COLUMN));
        }

        try {
            return pirCodeGenerator.generateCode(jobId, fullParams);
        } catch (Exception e) {
            throw new RuntimeException("生成PIR JSON配置失败: " + e.getMessage(), e);
        }
    }

    /**
     * 取消指定的 PIR 作业
     */
    public void cancel(String jobId) {
        CANCEL_FLAGS.put(jobId, Boolean.TRUE);
        log.info("[PIR] 取消标志已设置: {}", jobId);
    }

    /**
     * 构建在节点上执行的 Python 脚本
     * 注意：agent.py 使用 python 解释器执行 /tmp/ray_job_*.py，因此本脚本必须是 Python，
     *       不能是 bash，否则会被 Python 解析导致 SyntaxError。
     *
     *   - configFile    : 配置文件路径
     *   - jsonConfig   : JSON 格式的配置文件内容
     *   - command      : 调用 psi-main 的完整命令行
     */
    private String buildRunnerScript(String configFile, String jsonConfig, String command,
                                      String jobId, RunMode runMode) {
        // 转义 shell 命令中的反斜杠和双引号
        String escapedCommand = command.replace("\\", "\\\\").replace("\"", "\\\"");
        // JSON 内容转义：双引号和反斜杠
        String escapedJson = jsonConfig.replace("\\", "\\\\").replace("\"", "\\\"");

        StringBuilder script = new StringBuilder();
        script.append("#!/usr/bin/env python3\n");
        script.append("import subprocess, sys\n");
        script.append("print(\"TDS_PIR_STARTED=1 jobId=").append(jobId).append(" mode=").append(runMode).append("\")\n");
        // 写入 JSON 配置文件
        script.append("with open('").append(configFile.replace("\\", "\\\\")).append("', 'w') as f:\n");
        script.append("    f.write(\"").append(escapedJson).append("\")\n");
        script.append("proc = subprocess.run(\"").append(escapedCommand).append("\", shell=True)\n");
        script.append("EXIT_CODE = proc.returncode\n");
        script.append("if EXIT_CODE == 0:\n");
        script.append("    print(\"TDS_PIR_RESULT={\\\"taskId\\\":\\\"").append(jobId).append("\\\",\\\"status\\\":\\\"SUCCEEDED\\\"}\")\n");
        script.append("else:\n");
        script.append("    print(\"TDS_PIR_ERROR={\\\"taskId\\\":\\\"").append(jobId).append("\\\",\\\"exitCode\\\":\" + str(EXIT_CODE) + \"}\")\n");
        script.append("sys.exit(EXIT_CODE)\n");
        return script.toString();
    }

    // writeConfigFile / cleanupConfigFile 已废弃：原实现在 dos-api 容器（Java）里写文件，
    // 但脚本在 ray-node 容器里执行，会出现路径错位（"/tmp/pir_config_xxx.json 找不到"）。
    // 现改为：把配置以 base64 形式嵌入 Python 脚本，在执行节点本地写文件，再调用 psi-main。
    @SuppressWarnings("unused")
    private String writeConfigFile_removed(String jobId, String jsonConfig) {
        String fileName = "pir_config_" + jobId.replaceAll("[^A-Za-z0-9_-]", "_") + ".json";
        String configPath = "/tmp/" + fileName;
        try (FileWriter writer = new FileWriter(configPath)) {
            writer.write(jsonConfig);
        } catch (Exception e) {
            throw new RuntimeException("写入PIR配置文件失败: " + configPath, e);
        }
        return configPath;
    }

    @SuppressWarnings("unused")
    private void cleanupConfigFile_removed(String configPath) {
        try {
            new File(configPath).delete();
        } catch (Exception e) {
            log.warn("[PIR] 清理配置文件失败: {}", configPath);
        }
    }

    /**
     * 轮询等待作业完成
     */
    private Result waitForCompletion(String agentEndpoint, String submittedJobId, String originalJobId) {
        long deadline = System.currentTimeMillis() + pirTimeoutMs;
        int consecutiveFailures = 0;

        while (System.currentTimeMillis() < deadline) {
            if (Boolean.TRUE.equals(CANCEL_FLAGS.get(originalJobId))) {
                try {
                    agentClient.stopJob(agentEndpoint, submittedJobId);
                } catch (Exception e) {
                    log.warn("[PIR] 停止作业失败: {}", e.getMessage());
                }
                return Result.error("PIR任务已取消");
            }

            try {
                IAgentClient.TaskStatus status = agentClient.getTaskStatus(agentEndpoint, submittedJobId);
                if (status == null) {
                    consecutiveFailures++;
                    continue;
                }
                consecutiveFailures = 0;

                String state = status.getStatus();
                log.info("[PIR] jobId={}, status={}", submittedJobId, state);

                if ("SUCCEEDED".equals(state)) {
                    String stdout = status.getResult() != null ? status.getResult() : "";
                    return Result.success(stdout);
                } else if ("FAILED".equals(state)) {
                    String stderr = status.getError() != null ? status.getError() : "作业失败";
                    return Result.failure(-1, stderr);
                } else if ("STOPPED".equals(state)) {
                    return Result.error("作业被停止");
                }
            } catch (Exception e) {
                consecutiveFailures++;
                log.warn("[PIR] 查询状态异常: {}", e.getMessage());
                if (consecutiveFailures >= 5) {
                    return Result.error("连续查询失败 " + consecutiveFailures + " 次: " + e.getMessage());
                }
            }

            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Result.error("等待被中断");
            }
        }

        return Result.error("PIR执行超时（" + (pirTimeoutMs / 1000) + "秒）");
    }
}
