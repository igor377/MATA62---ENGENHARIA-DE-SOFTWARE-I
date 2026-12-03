package br.ufba.veridt.organization.internal.domain;

/**
 * Papel do membro na organização. Lista proposta na P13, ainda pendente com o cliente; o mecanismo da ADR-0003 não
 * depende dela. Vai para {@code shared} na ORG-03, junto com o contexto da sessão.
 */
public enum Role {

	ADMINISTRADOR, REGISTRADOR, CONSULTA

}
