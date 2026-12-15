package com.example.olamundo;

import java.time.Duration;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

public abstract class MongoIntegrationTest {
	private static final MongoDBContainer MONGO = new MongoDBContainer("mongo:7.0");
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
			.withStartupTimeout(Duration.ofMinutes(3));

	static {
		MONGO.start();
		POSTGRES.start();
	}

	@DynamicPropertySource
	static void mongoProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.mongodb.uri", MONGO::getReplicaSetUrl);
		registry.add("app.session.secure-cookie", () -> "false");
		registry.add("app.mail.async", () -> "false");
		registry.add("app.public-url", () -> "https://app.test");
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}
}
