package br.ufba.veridt.organization.internal.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * @param invitationUrl página do frontend que recebe o token do convite ({@code ?token=...})
 * @param invitationValidity validade do convite (P20: 7 dias)
 * @param invitationsPerHour convites enviados ou reenviados por organização em uma hora (FIM-04)
 * @param invitationsPerEmailPerHour convites para o mesmo e-mail em uma hora, somando todas as organizações
 */
@Validated
@ConfigurationProperties("veridt.organization")
public record OrganizationProperties(@NotBlank String invitationUrl,
		@DefaultValue("7d") @NotNull Duration invitationValidity, @DefaultValue("20") @Min(1) int invitationsPerHour,
		@DefaultValue("3") @Min(1) int invitationsPerEmailPerHour) {
}
