package br.ufba.veridt.identity;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Consulta de contas para outros módulos, sem que eles dependam da parte interna deste. Só leitura. */
public interface UserDirectory {

	Optional<UserSummary> find(UUID userId);

	/** As contas encontradas, em qualquer ordem; IDs sem conta são ignorados. */
	List<UserSummary> findAll(Collection<UUID> userIds);

	/** ID da conta com este e-mail, comparado sem diferenciar maiúsculas. */
	Optional<UUID> findIdByEmail(String email);

}
