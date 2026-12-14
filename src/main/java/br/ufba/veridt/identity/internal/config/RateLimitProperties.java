package br.ufba.veridt.identity.internal.config;

import java.time.Duration;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Limites de tentativas (FIM-04).
 *
 * @param loginWindow período em que as senhas erradas são contadas
 * @param loginPerAccountAndAddress erros de uma conta vindos do mesmo endereço
 * @param loginPerAddress erros de um endereço, somando todas as contas
 * @param loginPerAccount erros de uma conta, somando todos os endereços; é o mais alto para um terceiro não bloquear o
 * dono da conta com facilidade
 * @param resetInterval intervalo mínimo entre dois links de redefinição para o mesmo e-mail
 * @param resetPerAccountPerHour links de redefinição por e-mail em uma hora
 * @param resetPerAddressPerHour pedidos de redefinição por endereço em uma hora
 * @param passwordChangePerAccount senhas atuais erradas na troca de senha, por conta, na janela do login
 */
@Validated
@ConfigurationProperties("veridt.rate-limit")
public record RateLimitProperties(@DefaultValue("15m") @NotNull Duration loginWindow,
		@DefaultValue("5") @Min(1) int loginPerAccountAndAddress, @DefaultValue("30") @Min(1) int loginPerAddress,
		@DefaultValue("50") @Min(1) int loginPerAccount, @DefaultValue("60s") @NotNull Duration resetInterval,
		@DefaultValue("5") @Min(1) int resetPerAccountPerHour,
		@DefaultValue("20") @Min(1) int resetPerAddressPerHour,
		@DefaultValue("5") @Min(1) int passwordChangePerAccount) {
}
