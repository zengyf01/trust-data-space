# MEMORY.md - 项目长期事实

## 项目：可信数据空间 (trust-data-space)

### 关键技术决策

#### TDS-API 字符编码
- tds-api 的 Spring Boot 3.2，响应编码配置在 `server.servlet.encoding`（不是 `spring.servlet.encoding`）
- 加 `charset: UTF-8, force: true, enabled: true` 让响应头带 `Content-Type: application/json;charset=UTF-8`

#### MySQL 字符集
- 容器 MySQL 8.0 默认 latin1 客户端连接，必须在每个 init SQL 开头加 `SET NAMES utf8mb4`
- 所有 init 入口：根 `init.sql`、`backend/tds/sql/init_user_center.sql`（被 `SOURCE`）、`backend/datar/sql/init_datar.sql`、`backend/dos/sql/init_dos.sql`
- Mojibake 不可逆，修复只能"删 volume 重建"

#### SQL init 顺序
- `init_organization.sql` 会先创建 admin（f_id=1, 明文密码, 无 tenant_id）
- `init_user_center.sql` 后执行但被 INSERT IGNORE 跳过（username 唯一索引冲突）
- **结论**：`init_organization.sql` 不应自己创建 admin，统一交给 `init_user_center.sql`

#### 密码加密
- 代码用 `SM2Util.hash(password)`（org.bouncycastle SM2 实现）
- init 脚本注释里写的 SM3 加密值是错的占位符，不要用
- 明文密码也可以登录（代码 `password.equals(storedPassword)` fallback）

### 登录账号
- TDS: `admin / admin`（明文，明文密码 fallback）
- DATAR: `admin / admin`
- DOS: 待验证（dos-mysql 有独立容器）

### 服务端口
- TDS-API: 宿主机 8081 → 容器 8080 (context-path=/api/tds)
- DOS-API: 宿主机 8082 → 容器 8080 (context-path=/api/dos)
- DATAR-API: 宿主机 8083 → 容器 8083
- TDS-Frontend: 80
- TDS-Gateway: 8090
- TDS-MySQL: 3306, DOS-MySQL: 3307, DATAR-MySQL: 3308

### 反代配置要点
- 前后端通过 nginx 反代，nginx.conf 必须保留后端的 context path
- 示例：`location /api/tds/ { proxy_pass http://tds-api:8080/api/tds/; }`
- 错误：`proxy_pass http://tds-api:8080/;`（末尾斜杠会剥离 `/api/tds/`）

### Healthcheck 已知问题
- tds-api / dos-api / datar-api 用 `nc -z`，但 eclipse-temurin 镜像没装 `nc`
- tds-gateway 用 `curl /actuator/health`，但路由表为空（`New routes count: 0`），响应被 gateway 重置
- 这些 healthcheck 问题不影响业务功能
