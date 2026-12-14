package br.ufba.veridt.organization.internal.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import br.ufba.veridt.organization.internal.dto.ChangeRoleRequest;
import br.ufba.veridt.organization.internal.dto.MemberResponse;
import br.ufba.veridt.organization.internal.service.MemberService;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Permission;
import br.ufba.veridt.shared.tenancy.RequiresPermission;
import jakarta.validation.Valid;

/** Membros da organização ativa (ORG-05, ORG-07). Só o administrador. */
@RestController
@RequestMapping("/api/organizations/active/members")
@RequiresPermission(Permission.GERIR_ORGANIZACAO)
public class MemberController {

	private final MemberService members;

	public MemberController(MemberService members) {
		this.members = members;
	}

	@GetMapping
	public List<MemberResponse> list() {
		return members.list(OrganizationContext.require().organizationId());
	}

	@PutMapping("/{userId}/role")
	public MemberResponse changeRole(@PathVariable String userId, @Valid @RequestBody ChangeRoleRequest body,
			Authentication authentication) {
		return members.changeRole(OrganizationContext.require().organizationId(), actor(authentication), userId,
				body.role());
	}

	@DeleteMapping("/{userId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void remove(@PathVariable String userId, Authentication authentication) {
		members.remove(OrganizationContext.require().organizationId(), actor(authentication), userId);
	}

	private static UUID actor(Authentication authentication) {
		return UUID.fromString(authentication.getName());
	}

}
