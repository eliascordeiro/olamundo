package com.example.olamundo.mail;

public interface MailSender {
	void send(String to, String subject, String html, String text);
}
