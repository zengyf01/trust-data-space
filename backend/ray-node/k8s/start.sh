#!/bin/bash
set -e

# K8s环境下自动注册节点到DOS
# Pod启动后通过Downward API获取自身信息并注册

echo "=========================================="
echo "RAY K8s Node 启动"
echo "=========================================="
echo "Pod Name: $POD_NAME"
echo "Pod Namespace: $POD_NAMESPACE"
echo "Pod IP: $POD_IP"
echo "DOS API URL: $DOS_API_URL"
echo "Agent Port: $AGENT_PORT"
echo "Ray Port: $RAY_PORT"
echo "=========================================="

# 注册节点到DOS
register_node() {
    echo "[$(date)] 正在注册K8s节点到 DOS..."

    python3 << EOF
import requests
import os
import json

pod_name = os.environ.get('POD_NAME', 'unknown')
pod_namespace = os.environ.get('POD_NAMESPACE', 'default')
pod_ip = os.environ.get('POD_IP', 'unknown')
dos_api_url = os.environ.get('DOS_API_URL', 'http://dos-api.default.svc:8080')
ray_port = os.environ.get('RAY_PORT', '6379')

node_id = f"k8s-{pod_namespace}-{pod_name}"
node_name = pod_name
endpoint = f"{pod_ip}:{os.environ.get('AGENT_PORT', '8081')}"

url = f"{dos_api_url}/api/dos/privacy/node/k8s/register"
data = {
    "nodeName": node_name,
    "podIP": pod_ip,
    "namespace": pod_namespace,
    "rayPort": int(ray_port)
}

print(f"注册请求: {json.dumps(data, indent=2)}")
print(f"注册URL: {url}")

try:
    response = requests.post(url, json=data, timeout=15)
    print(f"注册响应: {response.status_code} - {response.text}")
    response.raise_for_status()
except Exception as e:
    print(f"注册失败: {e}")
    # K8s环境下注册失败不退出，继续启动agent（可能DOS API暂未就绪）
    print("继续启动Agent服务...")
EOF
}

# 发送心跳
send_heartbeat() {
    python3 << EOF
import requests
import os

pod_name = os.environ.get('POD_NAME', 'unknown')
pod_namespace = os.environ.get('POD_NAMESPACE', 'default')
pod_ip = os.environ.get('POD_IP', 'unknown')
dos_api_url = os.environ.get('DOS_API_URL', 'http://dos-api.default.svc:8080')

node_id = f"k8s-{pod_namespace}-{pod_name}"
endpoint = f"{pod_ip}:{os.environ.get('AGENT_PORT', '8081')}"

url = f"{dos_api_url}/api/dos/privacy/node/{node_id}/heartbeat"

try:
    response = requests.post(url, timeout=10)
    if response.status_code == 500 and "Node not found" in response.text:
        print(f"节点不存在，重新注册...")
        register_url = f"{dos_api_url}/api/dos/privacy/node/k8s/register"
        data = {
            "nodeName": pod_name,
            "podIP": pod_ip,
            "namespace": pod_namespace,
            "rayPort": int(os.environ.get('RAY_PORT', '6379'))
        }
        reg_response = requests.post(register_url, json=data, timeout=15)
        print(f"重新注册响应: {reg_response.text}")
    else:
        print(f"心跳响应: {response.text}")
except Exception as e:
    print(f"心跳失败: {e}")
EOF
}

# 启动Agent服务
start_agent_service() {
    echo "[$(date)] 启动 Agent 服务..."
    cd /app
    python3 agent.py &
    echo "Agent服务已启动，监听端口 ${AGENT_PORT:-8081}"
}

# 等待DOS API就绪
echo "[$(date)] 等待 DOS API 就绪..."
sleep 10

# 注册节点
register_node

# 启动Agent服务
start_agent_service

# 心跳循环
HEARTBEAT_INTERVAL=${HEARTBEAT_INTERVAL:-30}
echo "[$(date)] 开始心跳循环 (间隔: ${HEARTBEAT_INTERVAL}秒)..."
while true; do
    send_heartbeat
    sleep $HEARTBEAT_INTERVAL
done
