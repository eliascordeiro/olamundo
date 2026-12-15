package com.example.olamundo.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Usado quando não há chave do provedor: não envia nada e não registra o conteúdo (pode ter links com token). */
public class LoggingMailSender implements MailSender {
	private static final Logger log = LoggerFactory.getLogger(LoggingMailSender.class);

	@Override
	public void send(String to, String subject, String html, String text) {
		log.warn("E-mail '{}' não enviado: RESEND_API_KEY não configurada.", subject);
	}
}
