package br.ufba.veridt.capture.internal.web.live;

import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriTemplate;

import br.ufba.veridt.capture.internal.exception.CaptureNotFoundException;
import br.ufba.veridt.capture.internal.service.CaptureService;
import br.ufba.veridt.capture.internal.service.RunningCapture;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Permission;

/**
 * Só quem iniciou a captura, na organização ativa dela e com permissão de criar registros, acompanha ao vivo. Qualquer
 * outro caso (outra organização, outro membro, captura encerrada ou inexistente) responde 404: nunca revela que a
 * captura existe.
 */
@Component
class LiveCaptureHandshake implements HandshakeInterceptor {

	static final String CAPTURE_ATTRIBUTE = "veridt.captura";

	private static final UriTemplate PATH = new UriTemplate(LiveCaptureConfig.PATH);

	private final CaptureService captureService;

	LiveCaptureHandshake(CaptureService captureService) {
		this.captureService = captureService;
	}

	@Override
	public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
			Map<String, Object> attributes) {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		OrganizationContext organization = OrganizationContext.current();
		if (authentication == null || organization == null) {
			response.setStatusCode(HttpStatus.FORBIDDEN);
			return false;
		}
		if (!organization.role().allows(Permission.CRIAR_REGISTROS)) {
			response.setStatusCode(HttpStatus.FORBIDDEN);
			return false;
		}
		try {
			String raw = PATH.match(request.getURI().getPath()).get("id");
			if (raw == null) {
				throw new CaptureNotFoundException();
			}
			UUID id = UUID.fromString(raw);
			if (!id.toString().equalsIgnoreCase(raw)) {
				throw new CaptureNotFoundException();
			}
			RunningCapture capture = captureService.running(organization.organizationId(),
					UUID.fromString(authentication.getName()), id);
			attributes.put(CAPTURE_ATTRIBUTE, capture);
			return true;
		}
		catch (CaptureNotFoundException | IllegalArgumentException ex) {
			response.setStatusCode(HttpStatus.NOT_FOUND);
			return false;
		}
	}

	@Override
	public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
			Exception exception) {
	}

}
