package com.spark.backend_chat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
        "MONGODB_URI=mongodb://localhost:27017/respark_chat",
        "SERVER_PORT=0"
})
class BackendChatApplicationTests {

	@Test
	void contextLoads() {
	}

}
