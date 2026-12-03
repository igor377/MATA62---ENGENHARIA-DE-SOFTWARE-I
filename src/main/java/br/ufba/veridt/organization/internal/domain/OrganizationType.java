package br.ufba.veridt.organization.internal.domain;

/** Tipo da organização (ADR-0003). Todo usuário tem uma {@code PESSOAL}, da qual é o único membro. */
public enum OrganizationType {

	PESSOAL, ESCRITORIO, INSTITUICAO_PUBLICA

}
