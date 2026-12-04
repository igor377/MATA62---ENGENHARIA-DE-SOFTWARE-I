package br.ufba.veridt.shared.tenancy;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import br.ufba.veridt.shared.error.exception.ForbiddenException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Aplica as permissões declaradas nas rotas (ADR-0003). O que não for explicitamente permitido é negado: uma rota sem
 * {@link RequiresPermission} nem {@link PermissionNotRequired} responde 403, assim como um papel sem a permissão ou uma
 * sessão sem organização ativa.
 */
public class PermissionInterceptor implements HandlerInterceptor {

	static final String CODE = "PERMISSAO_NEGADA";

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
			return true;
		}
		if (find(method, PermissionNotRequired.class) != null) {
			return true;
		}
		throw denied();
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
