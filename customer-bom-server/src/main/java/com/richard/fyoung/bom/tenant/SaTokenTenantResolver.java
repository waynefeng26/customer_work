package com.richard.fyoung.bom.tenant;

import cn.dev33.satoken.stp.StpUtil;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/**
 * 从 Sa-Token 登录会话里读租户。与 admin 共享登录态（{@code sa-token.is-share=true}、同一 Redis），
 * 读的是 admin 登录时写入的同一个键 {@code tenantId}。
 *
 * <p>当前只支持用户自身归属租户。admin 的控制面"切换租户视角"、会话 epoch 与租户访问策略校验
 * 依赖 admin 的数据库服务，BOM 暂未接入——进入 P1 接真实业务前要补，见 CLAUDE.md 的多租户章节。</p>
 */
@Component
public class SaTokenTenantResolver implements BomTenantResolver {

    /** admin {@code TenantSession.KEY_TENANT_ID} 写入会话的键。 */
    static final String SESSION_KEY_TENANT_ID = "tenantId";

    @Override
    public String resolve(HttpServletRequest request) {
        if (!StpUtil.isLogin()) {
            return null;
        }
        Object tenant = StpUtil.getSession().get(SESSION_KEY_TENANT_ID);
        return tenant instanceof String s ? TenantContext.canonicalizeTenantId(s) : null;
    }
}
