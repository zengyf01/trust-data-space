FROM rayproject/ray:2.9.0-py310

# Switch to root for system package installation
USER root

# Install system dependencies required by SecretFlow/serving
# libgomp1: GNU OpenMP runtime, required by secretflow_serving_lib
RUN apt-get update && apt-get install -y --no-install-recommends \
    libgomp1 \
    && rm -rf /var/lib/apt/lists/*

# Create /data directory with proper permissions for ray user
RUN mkdir -p /data && chmod 777 /data

# Switch back to ray user for runtime
USER ray

# Why these specific pins (verified by test on 2026-09-01, do NOT change without re-validating):
#
#  - secretflow==1.10.0b1 (NOT 1.14.0b0 / NOT secretflow-lite):
#      PyPI 上 pir_setup / pir_query 唯一存在的版本区间是 1.5.x–1.10.0b1（1.11.0b1 后
#      被 apsi_send/apsi_receive 替代）。1.10.0b1 是最后一个含 pir_setup 的版本。
#      同时 psi-main 二进制仍来自 psi-anolis8:latest（v0.5.0b0），包含 APSI 协议，
#      与 spu.pir_query 内置的 PIR_PROTOCOL_KEYWORD_PIR_APSI 兼容。
#
#  - ray 不再 pin：secretflow==1.10.0b1 要求 ray==2.9.3，与 base image 的 ray==2.9.0
#      属于 2.9.x 同主版本，pip 升级到 2.9.3 即可（之前 pin ray==2.2.0 是 secretflow-lite
#      的需求；新版 secretflow 已无此约束）。spu/sf_heu 由 secretflow 传递依赖锁定。
RUN pip install --no-cache-dir \
    requests \
    numpy \
    pandas \
    scikit-learn \
    pyyaml \
    flask \
    pyarrow \
    scipy \
    && pip install --no-cache-dir \
        'secretflow==1.10.0b1'

# Copy PIR binary from official PSI image
# 二进制在镜像内 /root/main，ENTRYPOINT ["../main"]
COPY --from=secretflow-registry.cn-hangzhou.cr.aliyuncs.com/secretflow/psi-anolis8:latest \
    /root/main /usr/local/bin/psi-main

# Copy nsjail (optional, used by the binary)
COPY --from=secretflow-registry.cn-hangzhou.cr.aliyuncs.com/secretflow/psi-anolis8:latest \
    /usr/local/bin/nsjail /usr/local/bin/nsjail

# Create work directory
WORKDIR /app

# Only the files start.sh / agent.py are actually used by ENTRYPOINT.
# Earlier versions also copied psi_service.py / psi_server.py / psi_runner.py
# / test_agent_ports.py / data/ but start.sh never references them - they
# are dead code left over from a previous iteration.
COPY start.sh /app/start.sh
COPY agent.py /app/agent.py

# 银行业务场景数据 (横向联邦反欺诈 + 纵向联邦信用评分)
COPY banking-data/ /app/banking-data/
# Python 生成脚本 (镜像内未携带预生成数据时, 用它动态生成)
COPY data/generate_banking_data.py /app/data/generate_banking_data.py

# Expose Ray ports and Agent HTTP port
EXPOSE 6379 8265 10001 8081

# Entry point
ENTRYPOINT ["bash", "/app/start.sh"]
