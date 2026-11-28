package com.richard.fyoung.bom;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * BOM 转换 Agent 服务入口（编排器角色）。
 * <p>独立 Spring Boot 进程（端口 8083），通过 REST API 调用现有 SpringBoot BOM 匹配服务
 * 完成确定性处理（文件解析、Level 1~3 匹配），自建 AI 增强层（Level 0/4、AI 列映射、审核工作簿）。</p>
 */
@SpringBootApplication
@EnableScheduling
public class BomAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(BomAgentApplication.class, args);
    }
}
