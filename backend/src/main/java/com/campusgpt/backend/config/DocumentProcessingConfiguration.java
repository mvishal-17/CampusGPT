package com.campusgpt.backend.config;

import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class DocumentProcessingConfiguration {

    @Bean("documentProcessingExecutor")
    public ThreadPoolTaskExecutor documentProcessingExecutor(
            @Value("${app.document-processing.concurrency:1}") int concurrency,
            @Value("${app.document-processing.queue-capacity:20}") int queueCapacity) {
        if (concurrency < 1 || queueCapacity < 1) {
            throw new IllegalArgumentException("Invalid document processing executor limits");
        }
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(concurrency);
        executor.setMaxPoolSize(concurrency);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix("document-processing-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        return executor;
    }
}
