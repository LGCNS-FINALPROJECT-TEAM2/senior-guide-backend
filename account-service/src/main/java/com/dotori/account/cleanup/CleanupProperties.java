package com.dotori.account.cleanup;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 매일 정리 작업의 값. 하루에 한 번 도는 시각(cron)은 CleanupJob이 직접 읽는다. */
@ConfigurationProperties("dotori.cleanup")
record CleanupProperties(Duration phoneGuardKeep, int batch) {}
