package com.example.olamundo.auth;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Executor;

import com.example.olamundo.mail.MailSender;
import com.example.olamundo.mail.MailTemplates;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountRecoveryService {
	static final Duration RESET_TTL = Duration.ofMinutes(30);
	static final Duration VERIFY_TTL = Duration.ofHours(24);
	static final Duration COOLDOWN = Duration.ofSeconds(60);
	private final UserAccountRepository users;
	private final AuthTokenService tokens;
	private final MongoSessionRepository sessions;
	private final PasswordEncoder encoder;
	private final MailSender mail;
	private final Executor mailExecutor;
	private final String baseUrl;
	private final Clock clock = Clock.systemUTC();

	public AccountRecoveryService(UserAccountRepository users, AuthTokenService tokens,
			MongoSessionRepository sessions, PasswordEncoder encoder, MailSender mail, Executor mailExecutor,
			@Value("${app.public-url:http://localhost:5173}") String baseUrl) {
		this.users = users;
		this.tokens = tokens;
		this.sessions = sessions;
		this.encoder = encoder;
		this.mail = mail;
		this.mailExecutor = mailExecutor;
		this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
	}

	/** Sempre silencioso: quem chama não descobre se o e-mail tem conta. */
	public void requestPasswordReset(String email) {
		users.findByEmail(AuthService.normalizeEmail(email)).ifPresent(account -> {
			if (tokens.issuedRecently(account.id(), AuthTokenService.RESET, COOLDOWN)) {
				return;
			}
			String token = tokens.issue(account.id(), account.email(), AuthTokenService.RESET, RESET_TTL);
			var message = MailTemplates.resetPassword(account.name(), baseUrl + "/?redefinir=" + token);
			mailExecutor.execute(() -> mail.send(account.email(), message.subject(), message.html(), message.text()));
		});
	}

	public void resetPassword(String token, String newPassword) {
		var used = tokens.consume(token, AuthTokenService.RESET);
		var account = used.flatMap(value -> users.findById(value.userId()));
		if (account.isEmpty()) {
			throw invalidLink();
		}
		// Receber o link no e-mail prova a posse dele, então a conta também fica verificada.
		users.save(account.get().withPasswordHash(encoder.encode(newPassword)).verifiedAt(clock.instant()));
		sessions.deleteByPrincipal(account.get().email());
	}

	public void sendVerification(UserAccount account) {
		if (account.emailVerifiedAt() != null) {
			return;
		}
		String token = tokens.issue(account.id(), account.email(), AuthTokenService.VERIFY, VERIFY_TTL);
		var message = MailTemplates.verifyEmail(account.name(), baseUrl + "/?verificar=" + token);
		mailExecutor.execute(() -> mail.send(account.email(), message.subject(), message.html(), message.text()));
	}

	public void resendVerification(String email) {
		var account = users.findByEmail(email)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Conta indisponivel. Entre novamente."));
		if (account.emailVerifiedAt() != null) {
			return;
		}
		if (tokens.issuedRecently(account.id(), AuthTokenService.VERIFY, COOLDOWN)) {
			throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
					"Aguarde um minuto antes de pedir um novo e-mail.");
		}
		sendVerification(account);
	}

	public void verifyEmail(String token) {
		Optional<UserAccount> account = tokens.consume(token, AuthTokenService.VERIFY)
				.flatMap(value -> users.findById(value.userId()));
		if (account.isEmpty()) {
			throw invalidLink();
		}
		users.save(account.get().verifiedAt(clock.instant()));
	}

	private static ResponseStatusException invalidLink() {
		return new ResponseStatusException(HttpStatus.BAD_REQUEST,
				"Link inválido ou expirado. Peça um novo e tente novamente.");
	}
}
