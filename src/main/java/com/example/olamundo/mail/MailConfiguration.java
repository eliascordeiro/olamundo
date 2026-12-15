package com.example.olamundo.mail;

import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class MailConfiguration {

	@Bean
	MailSender mailSender(@Value("${app.mail.resend-api-key:}") String apiKey,
			@Value("${app.mail.from:Nexo <nao-responder@mail.nexovarejo.space>}") String from,
			@Value("${app.mail.resend-url:https://api.resend.com}") String url) {
		if (apiKey.isBlank()) {
			return new LoggingMailSender();
		}
		var factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(Duration.ofSeconds(5));
		factory.setReadTimeout(Duration.ofSeconds(10));
		var client = RestClient.builder().baseUrl(url)
				.requestFactory(factory)
				.defaultHeader("Authorization", "Bearer " + apiKey).build();
		return new ResendMailSender(client, from);
	}

	/** Envio fora da requisição: a resposta não revela se o e-mail existe nem espera o provedor. */
	@Bean
	Executor mailExecutor(@Value("${app.mail.async:true}") boolean async) {
		return async ? Executors.newVirtualThreadPerTaskExecutor() : Runnable::run;
	}
}
