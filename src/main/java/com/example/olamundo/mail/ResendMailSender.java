package com.example.olamundo.mail;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

public class ResendMailSender implements MailSender {
	private static final Logger log = LoggerFactory.getLogger(ResendMailSender.class);
	private final RestClient client;
	private final String from;

	public ResendMailSender(RestClient client, String from) {
		this.client = client;
		this.from = from;
	}

	@Override
	public void send(String to, String subject, String html, String text) {
		try {
			client.post().uri("/emails").contentType(MediaType.APPLICATION_JSON)
					.body(Map.of("from", from, "to", List.of(to), "subject", subject, "html", html, "text", text))
					.retrieve().toBodilessEntity();
		} catch (RuntimeException exception) {
			// Nunca registra o destinatário nem o corpo; só o motivo técnico.
			log.error("Falha ao enviar e-mail '{}' pelo Resend: {}", subject, exception.getMessage());
		}
	}
}
