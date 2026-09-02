package com.tds.dos.service.auth;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.tds.dos.common.exception.BusinessException;
import com.tds.dos.dal.msp.entity.TbUser;
import com.tds.dos.dal.msp.mapper.TbUserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * 认证服务实现
 *
 * <p>登录策略（按 tds.integration.enabled 控制）：</p>
 * <ul>
 *   <li>enabled=true：先调 TDS 用户中心；调通走 TDS 路径，调不通降级本地 tb_user 表。</li>
 *   <li>enabled=false：直接走本地 tb_user 表（DOS 完全脱离 TDS 运行）。</li>
 * </ul>
 */
@Service
public class AuthServiceImpl implements IAuthService {

    private static final Logger logger = LoggerFactory.getLogger(AuthServiceImpl.class);

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private TdsUserCenterClient tdsUserCenterClient;

    @Autowired
    private TbUserMapper tbUserMapper;

    @Value("${tds.integration.enabled:true}")
    private boolean tdsIntegrationEnabled;

    private static final String TOKEN_PREFIX = "dos:session:";
    private static final long TOKEN_EXPIRE_SECONDS = 2 * 60 * 60; // 2小时

    @Override
    public AuthDTO login(String username, String password) {
        return login(username, password, "DOS");
    }

    /**
     * 登录入口。优先调 TDS 用户中心（TDS_INTEGRATION_ENABLED=true 时），
     * 失败/关闭时降级到本地 tb_user 表。
     */
    public AuthDTO login(String username, String password, String appId) {
        if (username == null || password == null || username.isEmpty()) {
            throw new BusinessException("用户名或密码不能为空");
        }

        // TDS 集成开启时优先尝试 TDS 用户中心
        if (tdsIntegrationEnabled) {
            try {
                Map<String, Object> result = tdsUserCenterClient.login(username, password, appId);
                String userId = (String) result.get("userId");
                String token = (String) result.get("token");
                String refreshToken = (String) result.get("refreshToken");
                String tenantId = (String) result.get("tenantId");

                return buildAndStoreSession(username, userId, tenantId, token, refreshToken, "TDS");
            } catch (Exception e) {
                // 业务异常（TDS 已显式拒绝）不再降级，避免掩盖权限问题
                if (e instanceof BusinessException
                        && !TdsUserCenterClient.ERR_INTEGRATION_DISABLED.equals(e.getMessage())) {
                    logger.warn("TDS 用户中心拒绝登录 username={}, err={}", username, e.getMessage());
                    throw new BusinessException("登录失败：" + e.getMessage());
                }
                // 网络/超时/集成关闭等"不可用"场景降级到本地表
                logger.warn("TDS 用户中心不可用，降级本地 tb_user 表: username={}, err={}",
                        username, e.getMessage());
            }
        } else {
            logger.info("TDS_INTEGRATION_ENABLED=false，直接走本地 tb_user 表登录: username={}", username);
        }

        // 降级：本地 tb_user 表验证
        return loginLocal(username, password);
    }

    /**
     * 本地表登录：查 tb_user（启用、未删除、密码匹配）。
     * <p>密码字段当前按明文比对（演示用）；
     * 接入正式环境时应改为 SM3/BCrypt 摘要比对。</p>
     */
    private AuthDTO loginLocal(String username, String password) {
        LambdaQueryWrapper<TbUser> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(TbUser::getfUsername, username)
               .eq(TbUser::getfDeleteMark, 0)
               .eq(TbUser::getfEnabled, 1)
               .last("LIMIT 1");
        TbUser user = tbUserMapper.selectOne(wrapper);

        if (user == null) {
            throw new BusinessException("用户名或密码错误");
        }
        if (!password.equals(user.getfPassword())) {
            throw new BusinessException("用户名或密码错误");
        }
        if ("LOCKED".equalsIgnoreCase(user.getfStatus())) {
            throw new BusinessException("账号已被锁定");
        }

        String token = generateToken();
        String refreshToken = UUID.randomUUID().toString().replace("-", "");
        String tenantId = user.getfRole() != null ? user.getfRole() : "DOS_LOCAL";

        logger.info("本地登录成功: username={}, userId={}", username, user.getfUserId());
        return buildAndStoreSession(username, user.getfUserId(), tenantId, token, refreshToken, "LOCAL");
    }

    /**
     * 构造 AuthDTO 并写入 Redis 会话。
     */
    private AuthDTO buildAndStoreSession(String username, String userId, String tenantId,
                                          String token, String refreshToken, String source) {
        // 保存到 Redis (DOS 本地会话)
        String sessionKey = TOKEN_PREFIX + token;
        redisTemplate.opsForHash().put(sessionKey, "userId", userId != null ? userId : "");
        redisTemplate.opsForHash().put(sessionKey, "username", username);
        redisTemplate.opsForHash().put(sessionKey, "tenantId", tenantId != null ? tenantId : "");
        redisTemplate.opsForHash().put(sessionKey, "source", source);
        redisTemplate.expire(sessionKey, java.time.Duration.ofSeconds(TOKEN_EXPIRE_SECONDS));

        // 保存 RefreshToken
        String refreshKey = "dos:refresh:" + refreshToken;
        redisTemplate.opsForValue().set(refreshKey, token);
        redisTemplate.expire(refreshKey, java.time.Duration.ofSeconds(TOKEN_EXPIRE_SECONDS * 2L));

        AuthDTO auth = new AuthDTO();
        auth.setUserId(userId);
        auth.setUserName(username);
        auth.setTenantId(tenantId);
        auth.setToken(token);
        auth.setSessionId(token);
        auth.setRefreshToken(refreshToken);
        auth.setExpireTime(LocalDateTime.now().plusHours(2));

        logger.info("DOS 登录成功 [{}]: username={}, userId={}", source, username, userId);
        return auth;
    }

    @Override
    public AuthDTO ssoCallback(String code, String state) {
        // TODO: 实现SSO回调 - 需要TDS用户中心支持SSO
        throw new BusinessException("SSO登录暂未实现");
    }

    @Override
    public AuthDTO refreshToken(String refreshToken) {
        if (refreshToken == null || refreshToken.isEmpty()) {
            throw new BusinessException("RefreshToken不能为空");
        }

        String refreshKey = "dos:refresh:" + refreshToken;
        String oldToken = redisTemplate.opsForValue().get(refreshKey);

        if (oldToken == null) {
            throw new BusinessException("RefreshToken已过期");
        }

        // 删除旧Token
        String oldSessionKey = TOKEN_PREFIX + oldToken;
        redisTemplate.delete(oldSessionKey);
        redisTemplate.delete(refreshKey);

        // 生成新Token
        String newToken = generateToken();
        String newRefreshToken = UUID.randomUUID().toString().replace("-", "");

        // 获取用户信息
        String userId = (String) redisTemplate.opsForHash().get(oldSessionKey, "userId");
        String username = (String) redisTemplate.opsForHash().get(oldSessionKey, "username");
        String tenantId = (String) redisTemplate.opsForHash().get(oldSessionKey, "tenantId");

        // 保存新Token
        String sessionKey = TOKEN_PREFIX + newToken;
        redisTemplate.opsForHash().put(sessionKey, "userId", userId != null ? userId : "");
        redisTemplate.opsForHash().put(sessionKey, "username", username != null ? username : "");
        redisTemplate.opsForHash().put(sessionKey, "tenantId", tenantId != null ? tenantId : "");
        redisTemplate.opsForHash().put(sessionKey, "tdsToken", oldToken);
        redisTemplate.expire(sessionKey, java.time.Duration.ofSeconds(TOKEN_EXPIRE_SECONDS));

        // 保存新RefreshToken
        String newRefreshKey = "dos:refresh:" + newRefreshToken;
        redisTemplate.opsForValue().set(newRefreshKey, newToken);
        redisTemplate.expire(newRefreshKey, java.time.Duration.ofSeconds(TOKEN_EXPIRE_SECONDS * 2L));

        // 构建返回结果
        AuthDTO auth = new AuthDTO();
        auth.setUserId(userId);
        auth.setUserName(username);
        auth.setTenantId(tenantId);
        auth.setToken(newToken);
        auth.setSessionId(newToken);
        auth.setRefreshToken(newRefreshToken);
        auth.setExpireTime(LocalDateTime.now().plusHours(2));

        return auth;
    }

    @Override
    public void logout(String token) {
        if (token == null || token.isEmpty()) {
            return;
        }

        String sessionKey = TOKEN_PREFIX + token;
        String tdsToken = (String) redisTemplate.opsForHash().get(sessionKey, "tdsToken");

        // 删除DOS本地会话
        redisTemplate.delete(sessionKey);

        // TODO: 调用TDS用户中心登出

        logger.info("DOS登出成功: token={}", token);
    }

    @Override
    public boolean verifyToken(String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }

        String sessionKey = TOKEN_PREFIX + token;
        return Boolean.TRUE.equals(redisTemplate.hasKey(sessionKey));
    }

    private String generateToken() {
        return "TOKEN_" + System.currentTimeMillis() + "_" +
               UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
