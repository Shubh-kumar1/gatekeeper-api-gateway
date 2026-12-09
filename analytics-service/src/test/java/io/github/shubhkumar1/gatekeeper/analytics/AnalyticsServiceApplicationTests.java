package io.github.shubhkumar1.gatekeeper.analytics;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "spring.kafka.listener.auto-startup=false")
class AnalyticsServiceApplicationTests {

	@Test
	void contextLoads() {
	}

}
