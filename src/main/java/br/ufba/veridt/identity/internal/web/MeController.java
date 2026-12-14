package br.ufba.veridt.identity.internal.web;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import br.ufba.veridt.identity.internal.dto.ChangePasswordRequest;
import br.ufba.veridt.identity.internal.dto.UpdateOabRegistrationsRequest;
import br.ufba.veridt.identity.internal.dto.UpdateProfileRequest;
import br.ufba.veridt.identity.internal.dto.UserResponse;
import br.ufba.veridt.identity.internal.service.CurrentUserService;
import br.ufba.veridt.identity.internal.service.ProfileService;
import br.ufba.veridt.identity.internal.service.ResponsiblePersons;
import br.ufba.veridt.shared.session.ResponsiblePerson;
import br.ufba.veridt.shared.tenancy.PermissionNotRequired;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

/** Usuário da sessão atual. Sem sessão, a cadeia de segurança responde 401 antes de chegar aqui. */
@RestController
@PermissionNotRequired
@RequestMapping("/api/me")
public class MeController {

	private final CurrentUserService currentUser;
	private final ProfileService profile;
	private final ResponsiblePersons responsiblePersons;

	public MeController(CurrentUserService currentUser, ProfileService profile,
			ResponsiblePersons responsiblePersons) {
		this.currentUser = currentUser;
		this.profile = profile;
		this.responsiblePersons = responsiblePersons;
	}

	@GetMapping
	public UserResponse me(Authentication authentication) {
		return currentUser.get(userId(authentication));
	}

	/** Altera o nome. A cópia do responsável nesta sessão (P5) é refeita na hora: a próxima captura já sai com ele. */
	@PatchMapping
	public UserResponse updateProfile(@Valid @RequestBody UpdateProfileRequest body, Authentication authentication,
			HttpServletRequest request) {
		UUID userId = userId(authentication);
		UserResponse updated = profile.updateProfile(userId, body, request.getSession().getId());
		responsiblePersons.forUser(userId)
			.ifPresent(person -> request.getSession().setAttribute(ResponsiblePerson.SESSION_ATTRIBUTE, person));
		return updated;
	}

	/** Troca a senha. Esta sessão continua, com outro ID; as demais sessões do usuário são encerradas. */
	@PutMapping("/password")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void changePassword(@Valid @RequestBody ChangePasswordRequest body, Authentication authentication,
			HttpServletRequest request) {
		profile.changePassword(userId(authentication), body, request.getSession().getId());
		request.changeSessionId();
	}

	/** Substitui as inscrições na OAB do advogado. Elas não vão para a cópia do responsável nem para os registros. */
	@PutMapping("/oab-registrations")
	public UserResponse updateOabRegistrations(@Valid @RequestBody UpdateOabRegistrationsRequest body,
			Authentication authentication) {
		return profile.updateOabRegistrations(userId(authentication), body);
	}

	/** O principal é o UUID do usuário (ver {@code VeridtUserDetailsService}). */
	private static UUID userId(Authentication authentication) {
		return UUID.fromString(authentication.getName());
	}

}
