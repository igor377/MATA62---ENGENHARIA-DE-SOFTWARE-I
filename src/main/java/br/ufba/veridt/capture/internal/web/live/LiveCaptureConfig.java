package br.ufba.veridt.capture.internal.web.live;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import br.ufba.veridt.capture.internal.config.CaptureProperties;

/**
 * WebSocket da captura ao vivo (CAP-07). O handshake passa pela cadeia do Spring Security (cookie {@code SESSION}); a
 * origem é conferida porque a autenticação é por cookie e o navegador manda o cookie para qualquer site que abra o
 * WebSocket (sequestro de WebSocket entre sites).
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
class LiveCaptureConfig implements WebSocketConfigurer {

	static final String PATH = "/api/captures/{id}/live";

	private final LiveCaptureHandler handler;
	private final LiveCaptureHandshake handshake;
	private final CaptureProperties properties;

	LiveCaptureConfig(LiveCaptureHandler handler, LiveCaptureHandshake handshake, CaptureProperties properties) {
		this.handler = handler;
		this.handshake = handshake;
		this.properties = properties;
	}

	@Override
	public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
		registry.addHandler(handler, PATH)
			.addInterceptors(handshake)
			.setAllowedOrigins(properties.allowedOrigins().toArray(String[]::new));
	}

}
