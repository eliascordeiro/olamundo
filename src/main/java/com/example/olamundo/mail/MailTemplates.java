package com.example.olamundo.mail;

import org.springframework.web.util.HtmlUtils;

public final class MailTemplates {
	public record Message(String subject, String html, String text) {
	}

	private MailTemplates() {
	}

	public static Message resetPassword(String name, String link) {
		return build("Redefinir sua senha da Nexo", name,
				"Recebemos um pedido para redefinir a senha da sua conta. O link vale por 30 minutos e só pode ser usado uma vez.",
				"Redefinir senha", link,
				"Se você não fez esse pedido, ignore este e-mail: sua senha continua a mesma.");
	}

	public static Message verifyEmail(String name, String link) {
		return build("Confirme seu e-mail na Nexo", name,
				"Confirme que este e-mail é seu para manter a conta protegida e poder recuperar o acesso. O link vale por 24 horas.",
				"Confirmar e-mail", link,
				"Se você não criou uma conta na Nexo, ignore este e-mail.");
	}

	private static Message build(String subject, String name, String lead, String action, String link, String footer) {
		String first = name == null || name.isBlank() ? "" : name.strip().split("\\s+")[0];
		String hello = first.isEmpty() ? "Olá," : "Olá, " + first + ",";
		String html = """
				<!doctype html><html lang="pt-BR"><body style="margin:0;background:#f3f5ef;font-family:Arial,Helvetica,sans-serif;color:#1d2b24">
				<table role="presentation" width="100%%" cellpadding="0" cellspacing="0"><tr><td align="center" style="padding:32px 16px">
				<table role="presentation" width="520" cellpadding="0" cellspacing="0" style="max-width:520px;background:#ffffff;border-radius:12px;border:1px solid #dfe6d8">
				<tr><td style="padding:28px 32px 8px;font-size:22px;font-weight:700;color:#123d33">Nexo</td></tr>
				<tr><td style="padding:8px 32px;font-size:15px;line-height:1.6">%s<br><br>%s</td></tr>
				<tr><td style="padding:16px 32px"><a href="%s" style="display:inline-block;background:#123d33;color:#ffffff;text-decoration:none;padding:13px 26px;border-radius:8px;font-weight:700;font-size:15px">%s</a></td></tr>
				<tr><td style="padding:8px 32px;font-size:12px;line-height:1.6;color:#5d6b63">Se o botão não funcionar, copie e cole este endereço no navegador:<br><span style="word-break:break-all">%s</span></td></tr>
				<tr><td style="padding:16px 32px 28px;font-size:12px;line-height:1.6;color:#5d6b63">%s</td></tr>
				</table></td></tr></table></body></html>
				""".formatted(HtmlUtils.htmlEscape(hello), HtmlUtils.htmlEscape(lead), HtmlUtils.htmlEscape(link),
				HtmlUtils.htmlEscape(action), HtmlUtils.htmlEscape(link), HtmlUtils.htmlEscape(footer));
		String text = hello + "\n\n" + lead + "\n\n" + action + ": " + link + "\n\n" + footer + "\n";
		return new Message(subject, html, text);
	}
}
