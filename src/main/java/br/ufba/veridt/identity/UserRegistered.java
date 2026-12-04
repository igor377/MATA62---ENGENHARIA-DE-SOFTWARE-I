package br.ufba.veridt.identity;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

/**
 * Um usuário acabou de se cadastrar. Publicado dentro da transação do cadastro: listeners síncronos participam dela, e
 * se falharem o cadastro inteiro é desfeito. O {@code organization} o usa para criar a organização pessoal (ADR-0003).
 * <p>
 * Leva só o ID, sem e-mail, CPF ou nome: eventos podem acabar em logs.
 *
 * @param userId ID do usuário cadastrado
 */
public record UserRegistered(@NotNull UUID userId) {
}
