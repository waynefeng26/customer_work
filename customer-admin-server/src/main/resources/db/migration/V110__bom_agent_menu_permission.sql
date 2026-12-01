-- =============================================================================
-- BOM 转换 Agent 菜单与权限码（Phase A 接入层）
-- =============================================================================
-- 将 BOM 转换功能接入 admin 管理平台：
--   · 一级菜单「BOM 转换」
--   · 二级菜单「任务管理」「审核管理」
--   · 按钮权限 bom:create / bom:review / bom:admin
-- 超管通过 AdminStpInterfaceImpl 自动拥有全部权限，运营角色需手动分配。
-- =============================================================================

-- 一级菜单：与「系统管理」「AI 配置」「智能体工作区」平级
INSERT INTO `sys_permission` (`parent_id`, `perm_name`, `perm_code`, `type`, `path`, `icon`, `sort`)
SELECT 0, 'BOM 转换', 'bom', 1, '/bom', 'Document', 4
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `perm_code` = 'bom');

-- 二级菜单：任务管理、审核管理
INSERT INTO `sys_permission` (`parent_id`, `perm_name`, `perm_code`, `type`, `path`, `sort`)
SELECT `p`.`id`, '任务管理', 'bom-jobs', 1, '/bom/jobs', 1
FROM `sys_permission` `p`
WHERE `p`.`perm_code` = 'bom'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `perm_code` = 'bom-jobs');

INSERT INTO `sys_permission` (`parent_id`, `perm_name`, `perm_code`, `type`, `path`, `sort`)
SELECT `p`.`id`, '审核管理', 'bom-review-menu', 1, '/bom/review', 2
FROM `sys_permission` `p`
WHERE `p`.`perm_code` = 'bom'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `perm_code` = 'bom-review-menu');

-- 按钮/接口权限（挂在「任务管理」菜单下）
INSERT INTO `sys_permission` (`parent_id`, `perm_name`, `perm_code`, `type`, `sort`)
SELECT `p`.`id`, '创建BOM任务', 'bom:create', 2, 1
FROM `sys_permission` `p`
WHERE `p`.`perm_code` = 'bom-jobs'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `perm_code` = 'bom:create');

INSERT INTO `sys_permission` (`parent_id`, `perm_name`, `perm_code`, `type`, `sort`)
SELECT `p`.`id`, '审核BOM', 'bom:review', 2, 2
FROM `sys_permission` `p`
WHERE `p`.`perm_code` = 'bom-jobs'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `perm_code` = 'bom:review');

INSERT INTO `sys_permission` (`parent_id`, `perm_name`, `perm_code`, `type`, `sort`)
SELECT `p`.`id`, 'BOM管理', 'bom:admin', 2, 3
FROM `sys_permission` `p`
WHERE `p`.`perm_code` = 'bom-jobs'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `perm_code` = 'bom:admin');
