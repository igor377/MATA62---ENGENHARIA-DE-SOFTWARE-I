package br.ufba.veridt.shared.session;

import java.io.Serializable;
import java.util.Objects;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/**
 * Cópia do responsável guardada na sessão no login (P5): nome e CPF vão para o registro no início da captura, e o
 * e-mail recebe o aviso de conclusão. Assim {@code capture} não consulta {@code identity}, e o registro guarda os
 * valores do momento da captura.
 * <p>
 * Serializada pelo Spring Session JDBC: renomear a classe ou os campos invalida a cópia das sessões abertas, que o
 * {@code identity} refaz na requisição seguinte. Dados pessoais: nunca em logs, por isso o {@code toString} os omite.
 */
public record ResponsiblePerson(String name, String cpf, String email) implements Serializable {

	/** Atributo da sessão HTTP que guarda a cópia. */
	public static final String SESSION_ATTRIBUTE = "veridt.responsavel";

	public ResponsiblePerson {
		Objects.requireNonNull(name);
		Objects.requireNonNull(cpf);
		Objects.requireNonNull(email);
	}

	/** A cópia da sessão da requisição, ou nulo sem sessão ou sem cópia. */
	public static ResponsiblePerson of(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		return session != null && session.getAttribute(SESSION_ATTRIBUTE) instanceof ResponsiblePerson person ? person
				: null;
	}

	@Override
	public String toString() {
		return "ResponsiblePerson[...]";
	}

}
