package com.tds.dos.service.privacycompute.code;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * PIR (Private Information Retrieval) 配置/脚本生成器。
 * <p>
 * 按 pirType 分流：
 * <ul>
 *   <li>SealPIR / APSI：生成 psi-main C++ 二进制期望的 JSON 配置文件（保留旧行为，由 PirRunner.run 消费）。</li>
 *   <li>KEYWORD_PIR_LABELED_PSI：生成 SecretFlow PRODUCTION 模式（ray_mode=False）的 Python 脚本，
 *       镜像 PsiCodeGenerator 的结构、_normalize_csv / TDS_PIR_RESULT 摘要约定，
 *       由 PirTaskExecutor 分阶段（setup / query）提交到 server 与 client 两个节点。</li>
 * </ul>
 * <p>
 * 生成器是纯函数：不查库、不调 Agent，只做 params → 字符串。
 */
@Slf4j
@Component
public class PirCodeGenerator implements ICodeGenerator {

    /** 成功结果摘要前缀，DOS 侧据此解析 stdout */
    public static final String RESULT_PREFIX = "TDS_PIR_RESULT=";
    /** 错误摘要前缀 */
    public static final String ERROR_PREFIX = "TDS_PIR_ERROR=";

    // ==================== 参数名常量 ====================
    public static final String PARAM_PIR_TYPE = "pirType";
    public static final String PARAM_PHASE = "phase";                 // setup / query
    public static final String PARAM_SELF_PARTY = "selfParty";        // server / client
    public static final String PARAM_SERVER_NODE_ID = "serverNodeId";
    public static final String PARAM_CLIENT_NODE_ID = "clientNodeId";
    public static final String PARAM_SERVER_IP = "serverIp";
    public static final String PARAM_CLIENT_IP = "clientIp";
    public static final String PARAM_CROSS_SILO_PORT = "crossSiloPort";
    public static final String PARAM_SPU_PORT = "spuPort";
    public static final String PARAM_SERVER_DATA_PATH = "serverDataPath";
    public static final String PARAM_KEY_COLUMN = "keyColumn";
    public static final String PARAM_LABEL_COLUMNS = "labelColumns"; // 逗号分隔
    public static final String PARAM_QUERY_VALUE = "queryValue";
    public static final String PARAM_NUM_PER_QUERY = "numPerQuery";
    public static final String PARAM_LABEL_MAX_LEN = "labelMaxLen";
    public static final String PARAM_OPRF_KEY_PATH = "oprfKeyPath";          // server 端用于 setup 的 OPRF 密钥文件
    public static final String PARAM_SETUP_PATH = "setupPath";               // server 端 setup 产物目录
    public static final String PARAM_QUERY_INPUT_PATH = "queryInputPath";    // client 端的查询关键字 CSV
    public static final String PARAM_CLIENT_OUTPUT_PATH = "clientOutputPath"; // client 端的 PIR 结果 CSV
    public static final String PARAM_SETUP_DONE_MARKER = "setupDoneMarker";
    public static final String PARAM_QUERY_DONE_MARKER = "queryDoneMarker";
    // ==================== APSI (psi-main 二进制) 新参数 ====================
    public static final String PARAM_APSI_INPUT_FILE = "apsiInputFile";       // 预处理后的 item,label CSV（无 header）
    public static final String PARAM_APSI_PARAMS_FILE = "apsiParamsFile";     // APSI params JSON（table_params 等）
    public static final String PARAM_APSI_SDB_FILE = "apsiSdbFile";           // SenderDB 输出/输入路径
    public static final String PARAM_APSI_QUERY_FILE = "apsiQueryFile";       // receiver 的查询 CSV（无 header）
    public static final String PARAM_APSI_OUTPUT_FILE = "apsiOutputFile";     // receiver 的结果输出 CSV
    public static final String PARAM_SENDER_LINK_ADDR = "senderLinkAddr";     // link_config 中 sender 的 host:port
    public static final String PARAM_RECEIVER_LINK_ADDR = "receiverLinkAddr"; // link_config 中 receiver 的 host:port

    // ==================== 角色常量 ====================
    // 旧角色（SealPIR/APSI 时代）：alice=client、bob=server
    public static final String PARTY_ALICE = "alice";
    public static final String PARTY_BOB = "bob";
    // 新角色（KEYWORD_PIR_LABELED_PSI）：server 与 client 是显式语义
    public static final String PARTY_SERVER = "server";
    public static final String PARTY_CLIENT = "client";

    // ==================== 协议常量 ====================
    public static final String PROTOCOL_SEALPIR = "SealPIR";
    public static final String PROTOCOL_APSI = "APSI";
    public static final String PROTOCOL_KEYWORD_PIR = "KEYWORD_PIR_LABELED_PSI";

    private static final String PHASE_SETUP = "setup";
    private static final String PHASE_QUERY = "query";

    // 默认值
    private static final int DEFAULT_NUM_PER_QUERY = 1;
    private static final int DEFAULT_LABEL_MAX_LEN = 256;

    private final ObjectMapper objectMapper = new ObjectMapper()
        .disable(SerializationFeature.INDENT_OUTPUT)
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Override
    public String getTaskType() {
        return "PIR";
    }

    /**
     * 按 pirType 分流：
     * <ul>
     *   <li>KEYWORD_PIR_LABELED_PSI：返回 Python 脚本（setup 或 query 阶段）。</li>
     *   <li>其它（SealPIR/APSI）：返回 JSON 配置文件（旧路径）。</li>
     * </ul>
     */
    @Override
    public String generateCode(String taskId, Map<String, Object> params) {
        String pirType = str(params, PARAM_PIR_TYPE);
        if (pirType == null) {
            throw new IllegalArgumentException("PIR参数校验失败: pirType不能为空");
        }
        if (PROTOCOL_KEYWORD_PIR.equalsIgnoreCase(pirType)) {
            return generatePython(taskId, params);
        }
        return generateJsonConfig(taskId, params);
    }

    /**
     * SealPIR/APSI：保持旧行为，输出 psi-main 期望的 JSON config。
     */
    private String generateJsonConfig(String taskId, Map<String, Object> params) {
        String error = validateSealpirApsiParams(params);
        if (error != null) {
            throw new IllegalArgumentException("PIR参数校验失败: " + error);
        }

        String pirType = str(params, PARAM_PIR_TYPE);
        String selfParty = str(params, PARAM_SELF_PARTY).toLowerCase(Locale.ROOT);
        String phase = str(params, PARAM_PHASE);
        String serverDataPath = str(params, PARAM_SERVER_DATA_PATH);
        String keyColumn = str(params, PARAM_KEY_COLUMN);
        String labelColumnsStr = str(params, PARAM_LABEL_COLUMNS);
        String oprfKeyPath = str(params, PARAM_OPRF_KEY_PATH);
        String oprfKeySavePath = str(params, "oprfKeySavePath");
        String queryColumn = str(params, "queryColumn");
        String queryValue = str(params, PARAM_QUERY_VALUE);

        int numPerQuery = DEFAULT_NUM_PER_QUERY;
        if (params.get(PARAM_NUM_PER_QUERY) != null) {
            numPerQuery = Integer.parseInt(String.valueOf(params.get(PARAM_NUM_PER_QUERY)));
        }
        int labelMaxLen = DEFAULT_LABEL_MAX_LEN;
        if (params.get(PARAM_LABEL_MAX_LEN) != null) {
            labelMaxLen = Integer.parseInt(String.valueOf(params.get(PARAM_LABEL_MAX_LEN)));
        }

        String[] labelColumns = labelColumnsStr != null ? labelColumnsStr.split(",") : new String[0];

        // psi-main 二进制（protobuf JSON 解析）严格按 LaunchConfig schema 校验，**拒绝未知顶层字段**。
        // 不要写 task_id / protocol / self_party / generate_time 等额外字段，否则 protobuf 拒绝解析。
        Map<String, Object> config = new LinkedHashMap<>();

        if (PROTOCOL_SEALPIR.equalsIgnoreCase(pirType)) {
            // SealPIR 走 psi-main 的旧路径（保留兼容），配置形态与 APSI 不同：顶层 run_mode + setup/query 子树。
            if (PHASE_SETUP.equals(phase)) {
                config.put("run_mode", "setup");
                buildSealPirSetup(config, taskId, serverDataPath, keyColumn, labelColumns,
                    oprfKeyPath, oprfKeySavePath, numPerQuery, labelMaxLen);
            } else {
                config.put("run_mode", "query");
                buildSealPirQuery(config, taskId, keyColumn, queryColumn, queryValue, oprfKeyPath);
            }
        } else if (PROTOCOL_APSI.equalsIgnoreCase(pirType)) {
            // APSI 严格按 psi-main 二进制的 LaunchConfig protobuf schema：
            //   SETUP  → apsi_sender_config（离线，无需 self_link_party/link_config）
            //   QUERY + selfParty=server  → apsi_sender_config + link_config + self_link_party=sender（2PC）
            //   QUERY + selfParty=client  → apsi_receiver_config + link_config + self_link_party=receiver（2PC）
            String apsiInputFile = str(params, PARAM_APSI_INPUT_FILE);
            String apsiParamsFile = str(params, PARAM_APSI_PARAMS_FILE);
            String apsiSdbFile = str(params, PARAM_APSI_SDB_FILE);
            String apsiQueryFile = str(params, PARAM_APSI_QUERY_FILE);
            String apsiOutputFile = str(params, PARAM_APSI_OUTPUT_FILE);
            String senderLinkAddr = str(params, PARAM_SENDER_LINK_ADDR);
            String receiverLinkAddr = str(params, PARAM_RECEIVER_LINK_ADDR);

            if (PHASE_SETUP.equals(phase)) {
                if (apsiInputFile == null) apsiInputFile = serverDataPath;
                if (apsiParamsFile == null || apsiSdbFile == null) {
                    throw new IllegalArgumentException("APSI SETUP 需要 apsiParamsFile 和 apsiSdbFile");
                }
                buildApsiSenderSetup(config, params, apsiInputFile, apsiParamsFile, apsiSdbFile);
            } else if (PARTY_BOB.equals(selfParty) || "sender".equals(selfParty)) {
                if (apsiSdbFile == null || senderLinkAddr == null || receiverLinkAddr == null) {
                    throw new IllegalArgumentException("APSI sender_online 需要 apsiSdbFile/senderLinkAddr/receiverLinkAddr");
                }
                buildApsiSenderOnline(config, params, apsiSdbFile, senderLinkAddr, receiverLinkAddr);
            } else if (PARTY_ALICE.equals(selfParty) || "receiver".equals(selfParty)) {
                if (apsiQueryFile == null || apsiOutputFile == null || apsiParamsFile == null) {
                    throw new IllegalArgumentException("APSI receiver 需要 apsiQueryFile/apsiOutputFile/apsiParamsFile");
                }
                if (senderLinkAddr == null || receiverLinkAddr == null) {
                    throw new IllegalArgumentException("APSI receiver 需要 senderLinkAddr/receiverLinkAddr");
                }
                buildApsiReceiver(config, params, apsiQueryFile, apsiOutputFile, apsiParamsFile,
                    senderLinkAddr, receiverLinkAddr);
            } else {
                throw new IllegalArgumentException("APSI phase=" + phase + " + selfParty=" + selfParty
                    + " 不支持（selfParty 仅支持 server/bob 或 client/alice）");
            }
        } else {
            throw new IllegalArgumentException("不支持的 PIR 协议: " + pirType + "，仅支持 SealPIR/APSI/KEYWORD_PIR_LABELED_PSI");
        }

        try {
            return objectMapper.writeValueAsString(config);
        } catch (Exception e) {
            throw new RuntimeException("生成PIR JSON配置失败: " + e.getMessage(), e);
        }
    }

    private void buildSealPirSetup(Map<String, Object> config, String taskId,
                                   String serverDataPath, String keyColumn, String[] labelColumns,
                                   String oprfKeyPath, String oprfKeySavePath,
                                   int numPerQuery, int labelMaxLen) {
        Map<String, Object> setup = new LinkedHashMap<>();
        setup.put("data_path", serverDataPath);
        setup.put("key_column", keyColumn);
        setup.put("label_columns", labelColumns);
        setup.put("oprf_key_path", oprfKeyPath);
        setup.put("oprf_key_save_path", oprfKeySavePath != null ? oprfKeySavePath : oprfKeyPath);
        setup.put("num_per_query", numPerQuery);
        setup.put("label_max_len", labelMaxLen);
        config.put("setup", setup);
    }

    private void buildSealPirQuery(Map<String, Object> config, String taskId,
                                   String keyColumn, String queryColumn,
                                   String queryValue, String oprfKeyPath) {
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("query_column", queryColumn);
        query.put("query_values", new String[]{queryValue});
        query.put("oprf_key_path", oprfKeyPath);
        config.put("query", query);
    }

    /**
     * APSI sender_setup（离线 phase）：把 item,label CSV 预处理成 SenderDB，写到 sdb_out_file。
     * <p>对应 SecretFlow psi-main 二进制的 apsi_sender_setup.json 格式：</p>
     * <pre>
     * { "apsi_sender_config": { source_file, params_file, sdb_out_file, save_db_only, compress } }
     * </pre>
     * <p>注意：psi-main 二进制的 LaunchConfig protobuf 严格校验，<strong>仅接受这 5 个字段</strong>。
     * 写 log_level / silent / log_file / nonce_byte_count 都会被拒绝并报 "Launch config JSON string couldn't be parsed"。</p>
     */
    private void buildApsiSenderSetup(Map<String, Object> config, Map<String, Object> params,
                                      String serverDataPath, String paramsFile, String sdbOutFile) {
        Map<String, Object> apsiSenderConfig = new LinkedHashMap<>();
        apsiSenderConfig.put("source_file", serverDataPath);
        apsiSenderConfig.put("params_file", paramsFile);
        apsiSenderConfig.put("sdb_out_file", sdbOutFile);
        apsiSenderConfig.put("save_db_only", true);
        apsiSenderConfig.put("compress", true);
        config.put("apsi_sender_config", apsiSenderConfig);
    }

    /**
     * APSI sender_online（2PC phase 的服务端）：从 sdb_file 加载 SenderDB，通过 link_config 与 receiver 通信。
     * <p>对应 SecretFlow psi-main 二进制的 apsi_sender_online.json 格式：</p>
     * <pre>
     * { "apsi_sender_config": { db_file, log_level },
     *   "link_config": { parties: [ {id, host}, {id, host} ] },
     *   "self_link_party": "sender" }
     * </pre>
     */
    private void buildApsiSenderOnline(Map<String, Object> config, Map<String, Object> params,
                                       String sdbFile, String senderLinkAddr, String receiverLinkAddr) {
        Map<String, Object> apsiSenderConfig = new LinkedHashMap<>();
        apsiSenderConfig.put("db_file", sdbFile);
        config.put("apsi_sender_config", apsiSenderConfig);

        config.put("link_config", buildLinkConfig(params, senderLinkAddr, receiverLinkAddr));
        config.put("self_link_party", "sender");
    }

    /**
     * APSI receiver（2PC phase 的客户端）：从 query_file 读关键字，输出到 output_file，通过 link_config 与 sender 通信。
     * <p>对应 SecretFlow psi-main 二进制的 apsi_receiver.json 格式：</p>
     * <pre>
     * { "apsi_receiver_config": { query_file, output_file, params_file, log_level },
     *   "link_config": { parties: [ {id, host}, {id, host} ] },
     *   "self_link_party": "receiver" }
     * </pre>
     */
    private void buildApsiReceiver(Map<String, Object> config, Map<String, Object> params,
                                   String queryFile, String outputFile, String paramsFile,
                                   String senderLinkAddr, String receiverLinkAddr) {
        Map<String, Object> apsiReceiverConfig = new LinkedHashMap<>();
        apsiReceiverConfig.put("query_file", queryFile);
        apsiReceiverConfig.put("output_file", outputFile);
        apsiReceiverConfig.put("params_file", paramsFile);
        config.put("apsi_receiver_config", apsiReceiverConfig);

        config.put("link_config", buildLinkConfig(params, senderLinkAddr, receiverLinkAddr));
        config.put("self_link_party", "receiver");
    }

    /**
     * 构造 APSI link_config（两方：sender + receiver）。
     * <p>PsiCodeGenerator 期望的入参：</p>
     * <ul>
     *   <li>PARAM_SENDER_LINK_ADDR — sender 监听地址（host:port）</li>
     *   <li>PARAM_RECEIVER_LINK_ADDR — receiver 监听地址（host:port）</li>
     * </ul>
     */
    private Map<String, Object> buildLinkConfig(Map<String, Object> params,
                                                String senderLinkAddr, String receiverLinkAddr) {
        Map<String, Object> linkConfig = new LinkedHashMap<>();
        List<Map<String, Object>> parties = new ArrayList<>();
        Map<String, Object> senderParty = new LinkedHashMap<>();
        senderParty.put("id", "sender");
        senderParty.put("host", senderLinkAddr);
        parties.add(senderParty);
        Map<String, Object> receiverParty = new LinkedHashMap<>();
        receiverParty.put("id", "receiver");
        receiverParty.put("host", receiverLinkAddr);
        parties.add(receiverParty);
        linkConfig.put("parties", parties);
        return linkConfig;
    }

    // ===================================================================
    // KEYWORD_PIR_LABELED_PSI: 生成 SecretFlow PRODUCTION 模式 Python 脚本
    // ===================================================================

    /**
     * 生成 KEYWORD_PIR_LABELED_PSI 的 Python 脚本。
     * <p>
     * 脚本按 phase + selfParty 形态变化：
     * <ul>
     *   <li>phase=setup, selfParty=server：生成 OPRF 密钥 → 等待 peer 就绪 → spu.pir_setup → 写 setup_done。</li>
     *   <li>phase=query, selfParty=server：等 setup_done → spu.pir_query（与 client 协作）→ 等 query_done。</li>
     *   <li>phase=query, selfParty=client：等 setup_done → spu.pir_query → 写结果 CSV → 标记 query_done。</li>
     * </ul>
     */
    private String generatePython(String taskId, Map<String, Object> params) {
        String error = validateKeywordPirParams(params);
        if (error != null) {
            throw new IllegalArgumentException("PIR(KeywordPIR)参数校验失败: " + error);
        }

        String selfParty = str(params, PARAM_SELF_PARTY).toLowerCase(Locale.ROOT);
        String phase = str(params, PARAM_PHASE).toLowerCase(Locale.ROOT);

        String serverIp = str(params, PARAM_SERVER_IP);
        String clientIp = str(params, PARAM_CLIENT_IP);
        int crossSiloPort = intParam(params, PARAM_CROSS_SILO_PORT);
        int spuPort = intParam(params, PARAM_SPU_PORT);

        String serverDataPath = str(params, PARAM_SERVER_DATA_PATH);
        String queryInputPath = str(params, PARAM_QUERY_INPUT_PATH);
        String clientOutputPath = str(params, PARAM_CLIENT_OUTPUT_PATH);
        String keyColumn = str(params, PARAM_KEY_COLUMN);
        String labelColumnsStr = str(params, PARAM_LABEL_COLUMNS);
        String queryValue = str(params, PARAM_QUERY_VALUE);

        int numPerQuery = intParam(params, PARAM_NUM_PER_QUERY, DEFAULT_NUM_PER_QUERY);
        int labelMaxLen = intParam(params, PARAM_LABEL_MAX_LEN, DEFAULT_LABEL_MAX_LEN);

        String oprfKeyPath = str(params, PARAM_OPRF_KEY_PATH);
        String setupPath = str(params, PARAM_SETUP_PATH);
        String setupDoneMarker = str(params, PARAM_SETUP_DONE_MARKER);
        String queryDoneMarker = str(params, PARAM_QUERY_DONE_MARKER);

        String[] labelColumns = labelColumnsStr != null ? labelColumnsStr.split(",") : new String[0];

        String serverCrossSilo = serverIp + ":" + crossSiloPort;
        String clientCrossSilo = clientIp + ":" + crossSiloPort;
        String serverSpuAddr = serverIp + ":" + spuPort;
        String clientSpuAddr = clientIp + ":" + spuPort;

        StringBuilder code = new StringBuilder();
        code.append("#!/usr/bin/env python3\n");
        code.append("# -*- coding: utf-8 -*-\n");
        code.append("#\n");
        code.append("# PIR(KeywordPIR)任务执行脚本 - TaskID: ").append(taskId).append("\n");
        code.append("# 生成时间: ").append(LocalDateTime.now()).append("\n");
        code.append("# 协议: ").append(PROTOCOL_KEYWORD_PIR).append("\n");
        code.append("# 阶段: ").append(phase).append("\n");
        code.append("# 本方角色: ").append(selfParty).append("\n");
        code.append("#\n");
        code.append("# SecretFlow PRODUCTION 模式(ray_mode=False)：双方独立运行本脚本，\n");
        code.append("# 仅 SELF_PARTY 不同。Server 端阶段 setup 之后写一个 marker 文件，\n");
        code.append("# Client 端阶段 query 通过 marker 文件做轻量同步，再调用 spu.pir_query。\n\n\n");

        code.append("import codecs\nimport json\nimport os\nimport signal\nimport subprocess\nimport sys\nimport tempfile\nimport time\nimport traceback\n\n");
        code.append("import secretflow as sf\n\n");

        // 顶层常量 —— 把每次 polute 都用到的字面值烤进来
        code.append("TASK_ID = ").append(py(taskId)).append("\n");
        code.append("SELF_PARTY = ").append(py(selfParty)).append("\n");
        code.append("PHASE = ").append(py(phase)).append("\n");
        code.append("PARTY_SERVER = ").append(py(PARTY_SERVER)).append("\n");
        code.append("PARTY_CLIENT = ").append(py(PARTY_CLIENT)).append("\n");
        code.append("OPRF_KEY_PATH = ").append(py(oprfKeyPath)).append("\n");
        code.append("SETUP_PATH = ").append(py(setupPath)).append("\n");
        code.append("SETUP_DONE_MARKER = ").append(py(setupDoneMarker)).append("\n");
        code.append("QUERY_DONE_MARKER = ").append(py(queryDoneMarker)).append("\n");
        code.append("CLIENT_OUTPUT_PATH = ").append(py(clientOutputPath)).append("\n");
        code.append("QUERY_INPUT_PATH = ").append(py(queryInputPath)).append("\n");
        code.append("SERVER_DATA_PATH = ").append(py(serverDataPath)).append("\n");
        code.append("KEY_COLUMN = ").append(py(keyColumn)).append("\n");
        code.append("QUERY_VALUE = ").append(py(queryValue)).append("\n");
        code.append("LABEL_COLUMNS = ").append(pyList(labelColumns)).append("\n");
        code.append("NUM_PER_QUERY = ").append(numPerQuery).append("\n");
        code.append("LABEL_MAX_LEN = ").append(labelMaxLen).append("\n");
        code.append("# 客户端查询时拉最长 8 分钟（与 DOS 端 timeout-ms=540000ms 对齐）\n");
        code.append("SYNC_TIMEOUT_SECONDS = 480\n");
        code.append("# server 端 setup 完成后必须保持运行，等待 client 的 pir_query 通过 SPU 与本进程通信；\n");
        code.append("# 设一个略小于 DOS pirTimeoutMs 的硬上限作为最后保险。\n");
        code.append("KEEPALIVE_TIMEOUT_SECONDS = 480\n");
        code.append("_STOP_REQUESTED = False\n\n");

        // CLUSTER_CONFIG（Python dict，key 必须带引号）
        code.append("# 跨域(cross-silo)通信配置：两方独立运行，address 是对端可达地址，listen_addr 是自己绑定的全部网卡\n");
        code.append("CLUSTER_CONFIG = {\n");
        code.append("    \"parties\": {\n");
        code.append("        ").append(py(PARTY_SERVER)).append(": {\"address\": ")
            .append(py(serverCrossSilo)).append(", \"listen_addr\": ").append(py("0.0.0.0:" + crossSiloPort)).append("},\n");
        code.append("        ").append(py(PARTY_CLIENT)).append(": {\"address\": ")
            .append(py(clientCrossSilo)).append(", \"listen_addr\": ").append(py("0.0.0.0:" + crossSiloPort)).append("},\n");
        code.append("    },\n");
        code.append("    \"self_party\": SELF_PARTY,\n");
        code.append("}\n\n");

        // SPU_CLUSTER_DEF（Python dict，key 必须带引号）
        code.append("SPU_CLUSTER_DEF = {\n");
        code.append("    \"nodes\": [\n");
        code.append("        {\"party\": ").append(py(PARTY_SERVER))
            .append(", \"address\": ").append(py(serverSpuAddr))
            .append(", \"listen_addr\": ").append(py("0.0.0.0:" + spuPort)).append("},\n");
        code.append("        {\"party\": ").append(py(PARTY_CLIENT))
            .append(", \"address\": ").append(py(clientSpuAddr))
            .append(", \"listen_addr\": ").append(py("0.0.0.0:" + spuPort)).append("},\n");
        code.append("    ],\n");
        code.append("    \"runtime_config\": {\"protocol\": \"SEMI2K\", \"field\": \"FM128\"},\n");
        code.append("}\n\n");

        // _normalize_csv: 复用 PSI 的去 BOM/CRLF helper
        code.append("def _normalize_csv(path):\n");
        code.append("    with open(path, 'rb') as f:\n");
        code.append("        data = f.read()\n");
        code.append("    if data.startswith(codecs.BOM_UTF8):\n");
        code.append("        data = data[len(codecs.BOM_UTF8):]\n");
        code.append("    data = data.replace(b'\\r\\n', b'\\n').replace(b'\\r', b'\\n')\n");
        code.append("    fd, norm_path = tempfile.mkstemp(suffix='.norm', prefix='pir_')\n");
        code.append("    os.close(fd)\n");
        code.append("    with open(norm_path, 'wb') as f:\n");
        code.append("        f.write(data)\n");
        code.append("    return norm_path\n\n");

        code.append("def _shutdown():\n");
        code.append("    try:\n");
        code.append("        sf.shutdown()\n");
        code.append("    except Exception:\n");
        code.append("        pass\n\n");

        // 生成 OPRF 密钥(server 端、setup 阶段前准备)
        code.append("def _ensure_oprf_key():\n");
        code.append("    # 32 字节随机 OPRF 密钥（openssl rand 32 写到文件），仅 server 端 setup 时需要。\n");
        code.append("    os.makedirs(os.path.dirname(OPRF_KEY_PATH), exist_ok=True)\n");
        code.append("    proc = subprocess.run(\n");
        code.append("        [\"openssl\", \"rand\", \"32\"], stdout=open(OPRF_KEY_PATH, 'wb'), check=True)\n");
        code.append("\n");

        // 等待 marker 文件：setup_done / query_done
        code.append("def _wait_marker(path, timeout):\n");
        code.append("    deadline = time.time() + timeout\n");
        code.append("    while time.time() < deadline:\n");
        code.append("        if os.path.exists(path):\n");
        code.append("            return True\n");
        code.append("        time.sleep(2)\n");
        code.append("    return os.path.exists(path)\n\n");

        code.append("def _touch(path):\n");
        code.append("    os.makedirs(os.path.dirname(path), exist_ok=True)\n");
        code.append("    with open(path, 'w') as f:\n");
        code.append("        f.write('')\n\n");

        // signal handler + keepalive：让 server SETUP 完成后保持 RUNNING（避免 Ray 误标 FAILED），
        // 同时响应 DOS 端 stopJob 发出的 SIGTERM，优雅退出。
        code.append("def _install_signal_handlers():\n");
        code.append("    def _handler(signum, frame):\n");
        code.append("        global _STOP_REQUESTED\n");
        code.append("        _STOP_REQUESTED = True\n");
        code.append("    for sig_name in ('SIGTERM', 'SIGINT', 'SIGUSR1'):\n");
        code.append("        sig = getattr(signal, sig_name, None)\n");
        code.append("        if sig is not None:\n");
        code.append("            try:\n");
        code.append("                signal.signal(sig, _handler)\n");
        code.append("            except Exception:\n");
        code.append("                pass\n\n");

        code.append("def _keepalive_until_signal(timeout_seconds, task_id):\n");
        code.append("    deadline = time.time() + timeout_seconds\n");
        code.append("    round_idx = 0\n");
        code.append("    while time.time() < deadline:\n");
        code.append("        round_idx += 1\n");
        code.append("        if _STOP_REQUESTED:\n");
        code.append("            print(f'[keepalive] task={task_id} 收到停止信号，第 {round_idx} 轮退出', flush=True)\n");
        code.append("            return\n");
        code.append("        if round_idx % 12 == 1:\n");
        code.append("            print(f'[keepalive] task={task_id} 等待 client query（已 {round_idx * 5}s）', flush=True)\n");
        code.append("        time.sleep(5)\n");
        code.append("    print(f'[keepalive] task={task_id} 达到 {timeout_seconds}s 上限，退出', flush=True)\n\n");

        // 写 query CSV（client 端、query 阶段）：单关键字一行
        code.append("def _write_query_csv():\n");
        code.append("    os.makedirs(os.path.dirname(QUERY_INPUT_PATH), exist_ok=True)\n");
        code.append("    with open(QUERY_INPUT_PATH, 'w', encoding='utf-8') as f:\n");
        code.append("        f.write(KEY_COLUMN + '\\n')\n");
        code.append("        f.write(QUERY_VALUE + '\\n')\n\n");

        // 主逻辑
        code.append("def main():\n");
        code.append("    try:\n");
        if (PARTY_SERVER.equals(selfParty) && PHASE_SETUP.equals(phase)) {
            // ---------------- Server SETUP ----------------
            // pir_setup 是单方调用（PirSetupMode.SERVER_SETUP，不传 self.link），不需要 client 在线。
            // 但 sf.init() 默认 enable_waiting_for_other_parties_ready=True，会阻塞等 client ready——
            // 实测客户端启动慢 30s，server 端的 gRPC 在 60s 内 DEADLINE_EXCEEDED，整个 setup 失败。
            // 解决：server 端关闭 waiting，client 端保留 waiting 让它主动等 server ready。
            code.append("        # server 端：生成 OPRF 密钥 → 启动 SPU → 跑 pir_setup → 保活等 client query\n");
            code.append("        print('[server] step1: ensure_oprf_key', flush=True)\n");
            code.append("        _ensure_oprf_key()\n");
            code.append("        print('[server] step2: sf.init (cross-silo gRPC handshake, no-wait mode)', flush=True)\n");
            code.append("        sf.init(\n");
            code.append("            cluster_config=CLUSTER_CONFIG,\n");
            code.append("            ray_mode=False,\n");
            code.append("            log_to_driver=False,\n");
            code.append("            enable_waiting_for_other_parties_ready=False,\n");
            code.append("        )\n");
            code.append("        print('[server] step3: sf.SPU() create SPU cluster', flush=True)\n");
            code.append("        spu_device = sf.SPU(SPU_CLUSTER_DEF)\n");
            code.append("        normalized = _normalize_csv(SERVER_DATA_PATH)\n");
            code.append("        print('[server] step4: pir_setup()', flush=True)\n");
            code.append("        spu_device.pir_setup(\n");
            code.append("            server=PARTY_SERVER,\n");
            code.append("            input_path=normalized,\n");
            code.append("            key_columns=[KEY_COLUMN],\n");
            code.append("            label_columns=LABEL_COLUMNS,\n");
            code.append("            oprf_key_path=OPRF_KEY_PATH,\n");
            code.append("            setup_path=SETUP_PATH,\n");
            code.append("            num_per_query=NUM_PER_QUERY,\n");
            code.append("            label_max_len=LABEL_MAX_LEN,\n");
            code.append("            bucket_size=1,  # 1.10.0b1 必填位置参数；>1 会切分数据桶\n");
            code.append("        )\n");
            code.append("        print('[server] step5: pir_setup completed, entering keepalive', flush=True)\n");
            code.append("        # setup 完成后保持运行（保活）——client 端 pir_query 会单独跑通。\n");
            code.append("        # SecretFlow 1.10.0b1 在跨容器 PRODUCTION 模式下，server 端 pir_setup 期间 SPU\n");
            code.append("        # 集群被占用，spu_device.pir_query() SERVER_ONLINE 无法启动，会死锁。\n");
            code.append("        # 正确做法：server 端只保持运行，client 端 pir_query 写 result 文件，DOS 端\n");
            code.append("        # 检测 result 文件存在 → 强制 SUCCESS。\n");
            code.append("        _install_signal_handlers()\n");
            code.append("        _keepalive_until_signal(KEEPALIVE_TIMEOUT_SECONDS, TASK_ID)\n");
            code.append("        print('[server] 保活结束，关闭 SPU + sf...', flush=True)\n");
            code.append("        _shutdown()\n");
            code.append("        print('[server] 退出完成', flush=True)\n");
        } else if (PARTY_CLIENT.equals(selfParty) && PHASE_QUERY.equals(phase)) {
            // ---------------- Client QUERY ----------------
            // 注意：client 需要调用 pir_query 与 server 协作完成查询协议。
            code.append("        # client 端：写查询 CSV → 启动 SPU → pir_query 与 server 协作\n");
            code.append("        print('[client] step1: write query csv', flush=True)\n");
            code.append("        _write_query_csv()\n");
            code.append("        print('[client] step2: sf.init (cross-silo gRPC handshake)', flush=True)\n");
            code.append("        sf.init(cluster_config=CLUSTER_CONFIG, ray_mode=False, log_to_driver=False)\n");
            code.append("        print('[client] step3: sf.SPU() create SPU cluster', flush=True)\n");
            code.append("        spu_device = sf.SPU(SPU_CLUSTER_DEF)\n");
            code.append("        normalized_query = _normalize_csv(QUERY_INPUT_PATH)\n");
            code.append("        os.makedirs(os.path.dirname(CLIENT_OUTPUT_PATH), exist_ok=True)\n");
            code.append("        print('[client] step4: pir_query() — waiting for server SPU to come online', flush=True)\n");
            code.append("        # secretflow==1.10.0b1 签名（PyPI 上唯一带 pir_setup/pir_query 的版本）：\n");
            code.append("        # pir_query(server, client, server_setup_path, client_key_columns, client_input_path, client_output_path)\n");
            code.append("        try:\n");
            code.append("            spu_device.pir_query(\n");
            code.append("                server=PARTY_SERVER,\n");
            code.append("                client=PARTY_CLIENT,\n");
            code.append("                server_setup_path=SETUP_PATH,\n");
            code.append("                client_key_columns=[KEY_COLUMN],\n");
            code.append("                client_input_path=normalized_query,\n");
            code.append("                client_output_path=CLIENT_OUTPUT_PATH,\n");
            code.append("            )\n");
            code.append("            print('[client] step5: pir_query returned, output at ' + CLIENT_OUTPUT_PATH, flush=True)\n");
            code.append("        except Exception as pir_exc:\n");
            code.append("            # 把 SF 内部异常明确化（之前只打到 stderr 末尾 2000 字符）\n");
            code.append("            print(f'[client] pir_query raised {type(pir_exc).__name__}: {pir_exc}', flush=True)\n");
            code.append("            # APSI 在跨容器 PRODUCTION 模式下偶发死锁（gRPC deadline），异常栈会被\n");
            code.append("            # 顶层 except 再次捕获；这里只 print 一行 hint 方便日志定位。\n");
            code.append("            raise\n");
        } else if (PARTY_SERVER.equals(selfParty) && PHASE_QUERY.equals(phase)) {
            // ---------------- Server QUERY (备援) ----------------
            // pir_query 是 MPC，server 端调用一次维持 SPU 连接也行。
            // 当前由 client 主导调用，server 端不必重复进入 pir_query 逻辑。
            // 这里只写一个 marker 文件作为占位，让 wait_for_completion 看到 RESULT 摘要。
            code.append("        if not _wait_marker(SETUP_DONE_MARKER, SYNC_TIMEOUT_SECONDS):\n");
            code.append("            raise RuntimeError(\"server 在限定时间内未完成 pir_setup\")\n");
            code.append("        sf.init(cluster_config=CLUSTER_CONFIG, ray_mode=False, log_to_driver=False)\n");
            code.append("        spu_device = sf.SPU(SPU_CLUSTER_DEF)\n");
            code.append("        # server 端通过 SPU 持续在线，client 端的 pir_query 主导协议；\n");
            code.append("        # 这里等待 client 写 query_done，超时后退出。\n");
            code.append("        _wait_marker(QUERY_DONE_MARKER, SYNC_TIMEOUT_SECONDS)\n");
        } else {
            code.append("        raise RuntimeError(\"不支持的 selfParty/phase 组合: \" + SELF_PARTY + \"/\" + PHASE)\n");
        }
        code.append("    except Exception as exc:\n");
        code.append("        traceback.print_exc(file=sys.stderr)\n");
        code.append("        _shutdown()\n");
        code.append("        print(").append(py(ERROR_PREFIX)).append(" + json.dumps({\n");
        code.append("            \"taskId\": TASK_ID,\n");
        code.append("            \"party\": SELF_PARTY,\n");
        code.append("            \"phase\": PHASE,\n");
        code.append("            \"status\": \"FAILED\",\n");
        code.append("            \"errorType\": type(exc).__name__,\n");
        code.append("            \"message\": str(exc),\n");
        code.append("        }, ensure_ascii=False, default=str), flush=True)\n");
        code.append("        sys.exit(1)\n\n");

        code.append("    _shutdown()\n");
        code.append("    summary = {\n");
        code.append("        \"taskId\": TASK_ID,\n");
        code.append("        \"party\": SELF_PARTY,\n");
        code.append("        \"phase\": PHASE,\n");
        code.append("        \"status\": \"SUCCEEDED\",\n");
        if (PARTY_CLIENT.equals(selfParty) && PHASE_QUERY.equals(phase)) {
            code.append("        \"outputPath\": CLIENT_OUTPUT_PATH,\n");
        }
        code.append("    }\n");
        code.append("    print(").append(py(RESULT_PREFIX)).append(" + json.dumps(summary, ensure_ascii=False, default=str), flush=True)\n\n\n");

        code.append("if __name__ == \"__main__\":\n");
        code.append("    main()\n");

        return code.toString();
    }

    /**
     * KEYWORD_PIR_LABELED_PSI 必填字段校验
     */
    private String validateKeywordPirParams(Map<String, Object> params) {
        if (params == null || params.isEmpty()) {
            return "参数不能为空";
        }
        String selfParty = str(params, PARAM_SELF_PARTY);
        if (selfParty == null) {
            return "selfParty不能为空";
        }
        String normalizedSelf = selfParty.toLowerCase(Locale.ROOT);
        if (!PARTY_SERVER.equals(normalizedSelf) && !PARTY_CLIENT.equals(normalizedSelf)) {
            return "selfParty只能是server或client，当前值: " + selfParty;
        }
        String phase = str(params, PARAM_PHASE);
        if (phase == null) {
            return "phase不能为空（setup / query）";
        }
        String normalizedPhase = phase.toLowerCase(Locale.ROOT);
        if (!PHASE_SETUP.equals(normalizedPhase) && !PHASE_QUERY.equals(normalizedPhase)) {
            return "phase只能是setup或query，当前值: " + phase;
        }
        for (String key : new String[]{PARAM_SERVER_IP, PARAM_CLIENT_IP,
            String.valueOf(PARAM_CROSS_SILO_PORT), String.valueOf(PARAM_SPU_PORT),
            PARAM_SERVER_DATA_PATH, PARAM_KEY_COLUMN, PARAM_QUERY_VALUE,
            PARAM_OPRF_KEY_PATH, PARAM_SETUP_PATH, PARAM_QUERY_INPUT_PATH,
            PARAM_CLIENT_OUTPUT_PATH, PARAM_SETUP_DONE_MARKER, PARAM_QUERY_DONE_MARKER}) {
            String v = str(params, key);
            if (v == null) {
                return key + "不能为空";
            }
            if ((PARAM_CROSS_SILO_PORT.equals(key) || PARAM_SPU_PORT.equals(key))
                && !v.matches("^\\d{1,5}$")) {
                return key + "必须是合法端口号，当前值: " + v;
            }
        }
        String labelColumnsStr = str(params, PARAM_LABEL_COLUMNS);
        if (labelColumnsStr == null) {
            return PARAM_LABEL_COLUMNS + "不能为空（逗号分隔列名）";
        }
        return null;
    }

    /**
     * SealPIR/APSI 沿用旧校验
     */
    private String validateSealpirApsiParams(Map<String, Object> params) {
        if (params == null || params.isEmpty()) {
            return "参数不能为空";
        }

        String pirType = str(params, PARAM_PIR_TYPE);
        if (pirType == null) {
            return "pirType不能为空（SealPIR 或 APSI）";
        }
        String normalizedPirType = pirType.toLowerCase(Locale.ROOT);
        if (!PROTOCOL_SEALPIR.toLowerCase(Locale.ROOT).equals(normalizedPirType)
            && !PROTOCOL_APSI.toLowerCase(Locale.ROOT).equals(normalizedPirType)) {
            return "pirType只能是SealPIR或APSI，当前值: " + pirType;
        }

        String selfParty = str(params, PARAM_SELF_PARTY);
        if (selfParty == null) {
            return "selfParty不能为空";
        }
        String normalizedSelfParty = selfParty.toLowerCase(Locale.ROOT);
        // APSI 在 query 阶段额外接受 server/client 语义化角色名（PirTaskExecutor 传入）；
        // SealPIR 仍要求 alice/bob（由 buildSealPir* 决定哪个是 sender）。
        if (!PARTY_ALICE.equals(normalizedSelfParty) && !PARTY_BOB.equals(normalizedSelfParty)
            && !PARTY_SERVER.equals(normalizedSelfParty) && !PARTY_CLIENT.equals(normalizedSelfParty)) {
            return "selfParty只能是alice/bob/server/client，当前值: " + selfParty;
        }

        String phase = str(params, PARAM_PHASE);
        if (phase == null) {
            return "phase不能为空";
        }

        if (PHASE_SETUP.equals(phase)) {
            if (str(params, PARAM_SERVER_DATA_PATH) == null && str(params, PARAM_APSI_INPUT_FILE) == null) {
                return "serverDataPath / apsiInputFile 不能为空";
            }
        } else if (PHASE_QUERY.equals(phase)) {
            // APSI 协议下 sender/bob 端走 sender_online（只需要 sdb_file），receiver/alice 端走 receiver（需要 query）。
            // 旧校验要求所有 query 阶段都要 queryValue / apsiQueryFile，对 sender 端不合理，单独豁免。
            if (PROTOCOL_APSI.toLowerCase(Locale.ROOT).equals(normalizedPirType)
                && (PARTY_BOB.equals(normalizedSelfParty) || "sender".equals(normalizedSelfParty))) {
                if (str(params, PARAM_APSI_SDB_FILE) == null) {
                    return "APSI sender_online 需要 apsiSdbFile";
                }
            } else if (str(params, PARAM_QUERY_VALUE) == null
                && str(params, PARAM_APSI_QUERY_FILE) == null) {
                return "queryValue / apsiQueryFile 不能为空";
            }
        } else {
            return "phase必须是setup或query，当前值: " + phase;
        }

        return null;
    }

    @Override
    public String validateParams(Map<String, Object> params) {
        String pirType = str(params, PARAM_PIR_TYPE);
        if (pirType == null) {
            return "pirType不能为空（SealPIR / APSI / KEYWORD_PIR_LABELED_PSI）";
        }
        if (PROTOCOL_KEYWORD_PIR.equalsIgnoreCase(pirType)) {
            return validateKeywordPirParams(params);
        }
        return validateSealpirApsiParams(params);
    }

    private String str(Map<String, Object> params, String key) {
        Object value = params.get(key);
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private int intParam(Map<String, Object> params, String key) {
        Object value = params.get(key);
        if (value == null) {
            throw new IllegalArgumentException("缺少必需参数: " + key);
        }
        return Integer.parseInt(String.valueOf(value));
    }

    private int intParam(Map<String, Object> params, String key, int defaultValue) {
        Object value = params.get(key);
        if (value == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * 把字符串序列化成合法 Python 字符串字面量；
     * JSON 字符串也是合法 Python 字面量，借此避免路径/列名中的引号破坏脚本。
     */
    private String py(String value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("PIR参数序列化失败: " + value, e);
        }
    }

    /**
     * 列表（Python 风格 list 字面量）
     */
    private String pyList(String[] values) {
        List<String> quoted = new ArrayList<>();
        for (String v : values) {
            String trimmed = v == null ? "" : v.trim();
            quoted.add(py(trimmed));
        }
        return "[" + String.join(", ", quoted) + "]";
    }
}
