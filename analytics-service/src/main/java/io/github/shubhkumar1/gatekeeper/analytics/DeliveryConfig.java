package io.github.shubhkumar1.gatekeeper.analytics;

import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
class DeliveryConfig {
    @Bean
    DefaultErrorHandler analyticsFailureHandler(KafkaTemplate<Object, Object> template) {
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (record, failure) -> new TopicPartition(record.topic() + ".DLT", -1));
        recoverer.setFailIfSendResultIsError(true);
        var delay = new ExponentialBackOff(250, 2);
        delay.setMaxAttempts(3);
        return new DefaultErrorHandler(recoverer, delay);
    }
}
