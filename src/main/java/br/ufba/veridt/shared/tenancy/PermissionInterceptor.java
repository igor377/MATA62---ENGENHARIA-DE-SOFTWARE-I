package br.ufba.veridt.shared.tenancy;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import br.ufba.veridt.shared.error.exception.ConflictException;
import br.ufba.veridt.shared.error.exception.ForbiddenException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Aplica as permissões declaradas nas rotas (ADR-0003). O que não for explicitamente permitido é negado: uma rota sem
 * {@link RequiresPermission} nem {@link PermissionNotRequired} responde 403, assim como um papel sem a permissão ou uma
 * sessão sem organização ativa.
 * <p>
 * ORG-09: toda escrita numa rota que exige permissão traz no cabeçalho {@value #ORGANIZATION_HEADER} a organização que a
 * tela está mostrando. Se faltar ou não for a ativa (o usuário trocou de organização em outra aba), responde 409
 * {@code ORGANIZACAO_ATIVA_ALTERADA} antes do controller, sem gravar nada.
 */
public class PermissionInterceptor implements HandlerInterceptor {

	static final String CODE = "PERMISSAO_NEGADA";

	public static final String ORGANIZATION_HEADER = "X-Organizacao-Id";

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
		if (!(handler instanceof HandlerMethod method)) {
			return true;
		}
		RequiresPermission required = find(method, RequiresPermission.class);
		if (required != null) {
			OrganizationContext context = OrganizationContext.current();
			if (context == null || !context.role().allows(required.value())) {
				throw denied();
			}
			if (!isRead(request) && !context.organizationId().toString().equals(request.getHeader(ORGANIZATION_HEADER))) {
				throw new ConflictException("ORGANIZACAO_ATIVA_ALTERADA",
						"A organização ativa mudou. Recarregue a página antes de continuar.");
			}
			return true;
		}
		if (find(method, PermissionNotRequired.class) != null) {
			return true;
		}
		throw denied();
	}

	private static boolean isRead(HttpServletRequest request) {
		String method = request.getMethod();
		return "GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method);
	}

	/** A anotação do método vale sobre a da classe. */
	private static <A extends java.lang.annotation.Annotation> A find(HandlerMethod method, Class<A> type) {
		A onMethod = AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), type);
		return onMethod != null ? onMethod : AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), type);
	}

	private static ForbiddenException denied() {
		return new ForbiddenException(CODE, "Permissão negada.");
	}

}
