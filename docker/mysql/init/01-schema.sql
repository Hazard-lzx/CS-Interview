-- =====================================================================
-- CS Interview 全量建库建表脚本（docs/02-数据库设计.md v1.0）
-- MySQL 8.0 / utf8mb4 / 单库 cs_interview，21 张表
-- 由 docker-entrypoint-initdb.d 在 MySQL 容器首次初始化时自动执行
-- =====================================================================

CREATE DATABASE IF NOT EXISTS `cs_interview`
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

USE `cs_interview`;

-- =====================================================================
-- user 服务（5 表）
-- =====================================================================

CREATE TABLE `user` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `username`      VARCHAR(32)  NOT NULL COMMENT '用户名，登录凭证',
  `password_hash` VARCHAR(72)  NOT NULL COMMENT 'BCrypt 密文',
  `nickname`      VARCHAR(32)  NOT NULL DEFAULT '' COMMENT '昵称',
  `email`         VARCHAR(128) DEFAULT NULL,
  `avatar`        VARCHAR(512) DEFAULT NULL,
  `role`          TINYINT      NOT NULL DEFAULT 0 COMMENT '0学生 1管理员',
  `status`        TINYINT      NOT NULL DEFAULT 1 COMMENT '1正常 0禁用',
  `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_username` (`username`)
) ENGINE=InnoDB COMMENT='用户表';

CREATE TABLE `user_api_key` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`        BIGINT UNSIGNED NOT NULL,
  `provider`       VARCHAR(32)  NOT NULL COMMENT 'deepseek/bailian/moonshot/zhipu/openai/siliconflow/custom',
  `label`          VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '用户自定义备注名',
  `api_key_cipher` VARBINARY(512) NOT NULL COMMENT 'AES-GCM 密文(含nonce+tag)',
  `base_url`       VARCHAR(256) NOT NULL COMMENT 'OpenAI 兼容 base url',
  `model_name`     VARCHAR(64)  NOT NULL COMMENT '如 deepseek-chat / qwen-plus',
  `is_default`     TINYINT      NOT NULL DEFAULT 0,
  `status`         TINYINT      NOT NULL DEFAULT 1 COMMENT '1可用 0失效(连通性测试失败)',
  `last_test_at`   DATETIME     DEFAULT NULL,
  `last_test_ok`   TINYINT      DEFAULT NULL COMMENT '1成功 0失败',
  `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_user` (`user_id`)
) ENGINE=InnoDB COMMENT='用户自有 LLM Key';

CREATE TABLE `key_usage_stat` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`     BIGINT UNSIGNED NOT NULL,
  `key_id`      BIGINT UNSIGNED NOT NULL,
  `stat_date`   DATE         NOT NULL,
  `call_count`  INT          NOT NULL DEFAULT 0,
  `token_in`    BIGINT       NOT NULL DEFAULT 0 COMMENT '输入token累计',
  `token_out`   BIGINT       NOT NULL DEFAULT 0 COMMENT '输出token累计',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_key_date` (`key_id`, `stat_date`),
  KEY `idx_user_date` (`user_id`, `stat_date`)
) ENGINE=InnoDB COMMENT='Key 用量统计(日粒度)';

CREATE TABLE `resume` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`        BIGINT UNSIGNED NOT NULL,
  `file_name`      VARCHAR(255) NOT NULL,
  `oss_url`        VARCHAR(512) NOT NULL COMMENT '阿里云 OSS 对象地址',
  `file_hash`      CHAR(32)     DEFAULT NULL COMMENT 'MD5, 重复上传去重',
  `parse_status`   TINYINT      NOT NULL DEFAULT 0 COMMENT '0待解析 1完成 2失败',
  `parsed_content` JSON         DEFAULT NULL COMMENT '{"skills":[],"projects":[],"education":{}}',
  `is_active`      TINYINT      NOT NULL DEFAULT 1 COMMENT '1当前生效简历',
  `error_msg`      VARCHAR(255) DEFAULT NULL,
  `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_user_active` (`user_id`, `is_active`)
) ENGINE=InnoDB COMMENT='用户简历';

-- =====================================================================
-- question 服务（7 表）
-- =====================================================================

CREATE TABLE `knowledge_point` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `parent_id`     BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '0=根',
  `name`          VARCHAR(64)  NOT NULL COMMENT '如 MySQL索引 / TCP拥塞控制',
  `position_type` VARCHAR(16)  NOT NULL COMMENT 'backend/frontend/algorithm/test_ops/common',
  `description`   VARCHAR(255) DEFAULT '',
  `sort_order`    INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_parent` (`parent_id`),
  KEY `idx_position` (`position_type`)
) ENGINE=InnoDB COMMENT='知识点(树形)';

CREATE TABLE `question` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `type`          TINYINT      NOT NULL COMMENT '1选择题 2简答(八股) 3算法编程',
  `title`         VARCHAR(512) NOT NULL COMMENT '题干(短)',
  `content`       TEXT         COMMENT '题干详情(算法题含输入输出说明/示例)',
  `answer`        TEXT         COMMENT '标准答案(选择/简答)',
  `analysis`      TEXT         COMMENT '解析',
  `difficulty`    TINYINT      NOT NULL DEFAULT 2 COMMENT '1简单 2中等 3困难',
  `position_type` VARCHAR(16)  NOT NULL COMMENT '岗位方向',
  `language`      VARCHAR(16)  DEFAULT NULL COMMENT '算法题限定语言, NULL不限',
  `time_limit_ms`    INT       NOT NULL DEFAULT 2000 COMMENT '算法题: 默认2000ms',
  `memory_limit_kb`  INT       NOT NULL DEFAULT 262144 COMMENT '算法题: 默认256MB',
  `source`        VARCHAR(32)  NOT NULL DEFAULT 'imported' COMMENT 'imported/ai_generated/variant/manual',
  `origin_id`     BIGINT UNSIGNED DEFAULT NULL COMMENT '变式题指向母题',
  `status`        TINYINT      NOT NULL DEFAULT 1 COMMENT '1上架 0下架',
  `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_type_pos_diff` (`type`, `position_type`, `difficulty`),
  KEY `idx_origin` (`origin_id`),
  FULLTEXT KEY `ft_title` (`title`) WITH PARSER ngram COMMENT '兜底全文检索(ES为主)'
) ENGINE=InnoDB COMMENT='题目表';

CREATE TABLE `question_option` (
  `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `question_id`  BIGINT UNSIGNED NOT NULL,
  `option_key`   CHAR(1)      NOT NULL COMMENT 'A/B/C/D',
  `content`      VARCHAR(1024) NOT NULL,
  `is_correct`   TINYINT      NOT NULL DEFAULT 0,
  `sort_order`   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_question` (`question_id`)
) ENGINE=InnoDB COMMENT='选择题选项';

CREATE TABLE `question_test_case` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `question_id`    BIGINT UNSIGNED NOT NULL,
  `case_input`     TEXT         NOT NULL COMMENT 'stdin 输入',
  `expected_output` TEXT        NOT NULL COMMENT '期望 stdout(去尾空白后比对)',
  `is_sample`      TINYINT      NOT NULL DEFAULT 0 COMMENT '1示例用例(展示给用户)',
  `sort_order`     INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_question` (`question_id`)
) ENGINE=InnoDB COMMENT='算法题测试用例';

CREATE TABLE `question_kp` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `question_id` BIGINT UNSIGNED NOT NULL,
  `kp_id`       BIGINT UNSIGNED NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_q_kp` (`question_id`, `kp_id`),
  KEY `idx_kp` (`kp_id`)
) ENGINE=InnoDB COMMENT='题目知识点关联';

CREATE TABLE `question_code_meta` (
  `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `question_id`  BIGINT UNSIGNED NOT NULL COMMENT 'question.id = LeetCode 题号',
  `language`     VARCHAR(16)  NOT NULL COMMENT 'java/python3/javascript',
  `prelude_code` MEDIUMTEXT   NOT NULL COMMENT '文件头拼接块:java=import注入;python3=import+数据结构类定义;javascript=空串',
  `driver_code`  MEDIUMTEXT   NOT NULL COMMENT '文件尾拼接块:读stdin→构造入参→调用户方法→按约定格式打印(java含public class Main)',
  `starter_code` MEDIUMTEXT   NOT NULL COMMENT '前端编辑器默认骨架(LeetCode风格)',
  `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_question_lang` (`question_id`, `language`)
) ENGINE=InnoDB COMMENT='算法题 LeetCode 风格判题元数据(prelude+用户代码+driver)';

CREATE TABLE `question_correction` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `question_id` BIGINT UNSIGNED NOT NULL,
  `user_id`     BIGINT UNSIGNED NOT NULL,
  `content`     VARCHAR(1024) NOT NULL COMMENT '纠错描述',
  `status`      TINYINT NOT NULL DEFAULT 0 COMMENT '0待处理 1已采纳 2已驳回',
  `handler_id`  BIGINT UNSIGNED DEFAULT NULL COMMENT '处理人',
  `handle_note` VARCHAR(512) DEFAULT NULL COMMENT '处理备注',
  `created_at`  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_question` (`question_id`),
  KEY `idx_user` (`user_id`)
) ENGINE=InnoDB COMMENT='题目纠错';

CREATE TABLE `quiz_record` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`       BIGINT UNSIGNED NOT NULL,
  `question_id`   BIGINT UNSIGNED NOT NULL,
  `answer_content` TEXT         COMMENT '选择: 选项key / 简答: 文本 / 算法: 无(见judge_task)',
  `judge_task_id` BIGINT UNSIGNED DEFAULT NULL COMMENT '算法题关联判题任务',
  `is_correct`    TINYINT      DEFAULT NULL COMMENT '选择/算法: 客观判定; 简答: AI判定',
  `score`         INT          DEFAULT NULL COMMENT '简答AI评分0-100',
  `ai_feedback`   TEXT         COMMENT 'AI点评(简答)',
  `duration_ms`   INT          DEFAULT NULL,
  `client_request_id` VARCHAR(64) DEFAULT NULL COMMENT '客户端选择题提交幂等键',
  `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_client_request` (`user_id`, `client_request_id`),
  KEY `idx_user_time` (`user_id`, `created_at`),
  KEY `idx_question` (`question_id`)
) ENGINE=InnoDB COMMENT='刷题记录';

CREATE TABLE `wrong_book` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`        BIGINT UNSIGNED NOT NULL,
  `question_id`    BIGINT UNSIGNED NOT NULL,
  `wrong_count`    INT          NOT NULL DEFAULT 1,
  `error_tags`     VARCHAR(255) DEFAULT NULL COMMENT 'AI标注: 概念不清/边界遗漏/复杂度超标/语法错误',
  `status`         TINYINT      NOT NULL DEFAULT 1 COMMENT '1待消灭 0已掌握',
  `next_review_at` DATETIME     DEFAULT NULL COMMENT '间隔重复字段(二期启用)',
  `last_wrong_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_question` (`user_id`, `question_id`),
  KEY `idx_user_status` (`user_id`, `status`)
) ENGINE=InnoDB COMMENT='错题本';

-- =====================================================================
-- interview 服务（3 表）
-- =====================================================================

CREATE TABLE `interview_session` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`        BIGINT UNSIGNED NOT NULL,
  `position_type`  VARCHAR(16)  NOT NULL COMMENT '岗位方向',
  `interview_type` VARCHAR(16)  NOT NULL COMMENT 'technical技术面/bagu八股面/project项目面/hr HR面',
  `difficulty`     TINYINT      NOT NULL DEFAULT 2,
  `question_count` INT          NOT NULL DEFAULT 5 COMMENT '计划提问数',
  `config`         JSON         DEFAULT NULL COMMENT '扩展配置(题型权重等)',
  `resume_id`      BIGINT UNSIGNED DEFAULT NULL COMMENT '关联简历(简历驱动出题, 可空)',
  `thread_id`      VARCHAR(64)  NOT NULL COMMENT 'LangGraph thread_id(checkpointer恢复凭证)',
  `status`         TINYINT      NOT NULL DEFAULT 0 COMMENT '0待开始 1进行中 2已结束 3中断可恢复',
  `current_stage`  VARCHAR(32)  DEFAULT NULL COMMENT 'open/self_intro/bagu/followup/coding/closing',
  `started_at`     DATETIME     DEFAULT NULL,
  `ended_at`       DATETIME     DEFAULT NULL,
  `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_user_status` (`user_id`, `status`),
  KEY `idx_thread` (`thread_id`)
) ENGINE=InnoDB COMMENT='面试会话';

CREATE TABLE `interview_message` (
  `id`                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `session_id`          BIGINT UNSIGNED NOT NULL,
  `role`                TINYINT      NOT NULL COMMENT '0 AI面试官 1 用户 2 系统(阶段切换等)',
  `stage`               VARCHAR(32)  NOT NULL COMMENT '所属阶段',
  `content`             MEDIUMTEXT   NOT NULL,
  `client_request_id`   VARCHAR(64)  DEFAULT NULL COMMENT '客户端发言幂等键',
  `dispatch_status`     VARCHAR(20)  DEFAULT NULL COMMENT 'PENDING/DISPATCHING/COMPLETED/FAILED',
  `dispatch_started_at` DATETIME     DEFAULT NULL COMMENT '派发开始时间，用于单实例重启恢复',
  `meta`                JSON         DEFAULT NULL COMMENT '追问深度/评分快照/判题结果等',
  `created_at`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_session_client_request` (`session_id`, `client_request_id`),
  KEY `idx_session` (`session_id`, `id`),
  KEY `idx_dispatch_recovery` (`dispatch_status`, `dispatch_started_at`)
) ENGINE=InnoDB COMMENT='面试消息流水';

CREATE TABLE `interview_report` (
  `id`               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `session_id`       BIGINT UNSIGNED NOT NULL,
  `user_id`          BIGINT UNSIGNED NOT NULL,
  `overall_score`    INT          NOT NULL COMMENT '总分0-100',
  `dimension_scores` JSON         NOT NULL COMMENT '{"basics":..,"depth":..,"expression":..,"coding":..}',
  `summary`          TEXT         NOT NULL COMMENT '总评',
  `strengths`        JSON         NOT NULL COMMENT '["..."] 亮点',
  `weaknesses`       JSON         NOT NULL COMMENT '[{"kp":"MySQL索引","desc":"..."}]',
  `suggestions`      JSON         NOT NULL COMMENT '["..."] 改进建议',
  `question_reviews` JSON         DEFAULT NULL COMMENT '逐题复盘数组',
  `score_breakdown`  JSON         DEFAULT NULL COMMENT '总分计算公式、逐题权重与质量标记',
  `status`           TINYINT      NOT NULL DEFAULT 0 COMMENT '0生成中 1完成 2失败',
  `generation_dispatch_attempts` INT NOT NULL DEFAULT 0 COMMENT '报告生成请求投递尝试次数',
  `generation_next_attempt_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下次允许投递时间',
  `generation_dispatched_at` DATETIME DEFAULT NULL COMMENT 'Kafka确认投递时间,NULL=待投递',
  `created_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_session` (`session_id`),
  KEY `idx_report_dispatch` (`status`, `generation_dispatched_at`, `generation_next_attempt_at`),
  KEY `idx_user` (`user_id`, `created_at`)
) ENGINE=InnoDB COMMENT='面试报告';

-- =====================================================================
-- judge 服务（1 表）
-- =====================================================================

CREATE TABLE `judge_task` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `submission_no` VARCHAR(32)  NOT NULL COMMENT '对外展示编号(雪花/UUID)',
  `user_id`     BIGINT UNSIGNED NOT NULL,
  `question_id` BIGINT UNSIGNED NOT NULL,
  `session_id`  BIGINT UNSIGNED DEFAULT NULL COMMENT '面试内提交时关联',
  `language`    VARCHAR(16)  NOT NULL COMMENT 'java/python3/javascript',
  `code`        MEDIUMTEXT   NOT NULL,
  `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '0排队 1判题中 2完成 3失败(SE)',
  `result`      VARCHAR(8)   DEFAULT NULL COMMENT 'AC/WA/TLE/MLE/CE/SE',
  `passed_cases`  INT        DEFAULT NULL,
  `total_cases`  INT         DEFAULT NULL,
  `max_time_ms`  INT         DEFAULT NULL,
  `max_memory_kb` INT        DEFAULT NULL,
  `compile_error` TEXT       COMMENT '编译错误信息',
  `runtime_error` TEXT       COMMENT '运行错误(stderr节选)',
    `failed_case` JSON         DEFAULT NULL COMMENT '失败用例明细，Kafka重放时复用',
  `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `finished_at` DATETIME     DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_no` (`submission_no`),
  KEY `idx_user_time` (`user_id`, `created_at`),
  KEY `idx_question` (`question_id`),
  KEY `idx_session` (`session_id`)
) ENGINE=InnoDB COMMENT='判题任务';

-- =====================================================================
-- plan 服务（5 表）
-- =====================================================================

CREATE TABLE `user_profile` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`        BIGINT UNSIGNED NOT NULL,
  `target_position` VARCHAR(16)  NOT NULL COMMENT '目标岗位',
  `exam_deadline`  DATE         DEFAULT NULL COMMENT '备考截止(秋招/实习时间)',
  `self_level`     TINYINT      DEFAULT 2 COMMENT '自评1-5',
  `updated_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user` (`user_id`)
) ENGINE=InnoDB COMMENT='用户备考画像';

CREATE TABLE `mastery_snapshot` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`        BIGINT UNSIGNED NOT NULL,
  `kp_id`          BIGINT UNSIGNED NOT NULL,
  `mastery_score`  DECIMAL(5,4) NOT NULL DEFAULT 0.5000 COMMENT '0-1, EMA+时间衰减',
  `correct_rate`   DECIMAL(5,4) DEFAULT NULL,
  `sample_count`   INT          NOT NULL DEFAULT 0 COMMENT '累计样本数',
  `evidence_type`  VARCHAR(16)  DEFAULT NULL COMMENT 'QUIZ/INTERVIEW/JUDGE 最近来源',
  `updated_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_kp` (`user_id`, `kp_id`),
  KEY `idx_user_mastery` (`user_id`, `mastery_score`) COMMENT '弱项TopN查询'
) ENGINE=InnoDB COMMENT='知识点掌握度';

CREATE TABLE `behavior_event` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `event_key`   VARCHAR(128) DEFAULT NULL COMMENT 'Kafka消费幂等键',
  `user_id`     BIGINT UNSIGNED NOT NULL,
  `event_type`  VARCHAR(16)  NOT NULL COMMENT 'QUIZ/INTERVIEW/JUDGE',
  `kp_id`       BIGINT UNSIGNED DEFAULT NULL,
  `question_id` BIGINT UNSIGNED DEFAULT NULL,
  `session_id`  BIGINT UNSIGNED DEFAULT NULL,
  `score`       DECIMAL(5,2) DEFAULT NULL COMMENT '归一化0-100',
  `correct`     TINYINT      DEFAULT NULL,
  `payload`     JSON         DEFAULT NULL,
  `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
    UNIQUE KEY `uk_event_key` (`event_key`),
  KEY `idx_user_time` (`user_id`, `created_at`)
) ENGINE=InnoDB COMMENT='学习行为事件(Kafka消费落库)';

CREATE TABLE `study_plan` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id`         BIGINT UNSIGNED NOT NULL,
  `title`           VARCHAR(128) NOT NULL,
  `target_position` VARCHAR(16)  NOT NULL,
  `deadline`        DATE         DEFAULT NULL,
  `weak_kp_ids`     JSON         NOT NULL COMMENT '生成时的弱项快照',
  `status`          TINYINT      NOT NULL DEFAULT 1 COMMENT '1进行中 2已完成 0已废弃',
  `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_user` (`user_id`, `status`)
) ENGINE=InnoDB COMMENT='学习计划';

CREATE TABLE `plan_item` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `plan_id`       BIGINT UNSIGNED NOT NULL,
  `week_no`       TINYINT      NOT NULL COMMENT '第几周',
  `day_no`        TINYINT      DEFAULT NULL COMMENT '周内第几天(1-7), NULL=本周弹性',
  `content`       VARCHAR(512) NOT NULL COMMENT '任务描述',
  `kp_ids`        JSON         DEFAULT NULL COMMENT '关联知识点',
  `resource_type` VARCHAR(16)  DEFAULT NULL COMMENT 'quiz/interview/review',
  `resource_id`   BIGINT UNSIGNED DEFAULT NULL,
  `status`        TINYINT      NOT NULL DEFAULT 0 COMMENT '0待办 1完成',
  `completed_at`  DATETIME     DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_plan` (`plan_id`, `week_no`)
) ENGINE=InnoDB COMMENT='计划项';
