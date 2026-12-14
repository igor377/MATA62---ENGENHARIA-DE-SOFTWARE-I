package br.ufba.veridt.capture.internal.web.live;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator.OverflowStrategy;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import br.ufba.veridt.capture.internal.engine.InputEvent;
import br.ufba.veridt.capture.internal.security.UrlGuard;
import br.ufba.veridt.capture.internal.service.RunningCapture;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Captura ao vivo (CAP-07): o servidor manda os quadros JPEG da tela como mensagens binárias; o cliente manda as ações
 * em JSON ({@code {"type":"click","x":10,"y":20}}, {@code scroll} com {@code deltaX}/{@code deltaY}, {@code text},
 * {@code key}, {@code navigate} com {@code url}, {@code back}). Endereço digitado passa pelo bloqueio de SSRF antes de
 * chegar ao navegador. Um cliente lento perde quadros, nunca atrasa a gravação.
 */
@Component
class LiveCaptureHandler extends TextWebSocketHandler {

	private static final Logger log = LoggerFactory.getLogger(LiveCaptureHandler.class);

	private static final String VIEWER_ATTRIBUTE = "veridt.espectador";
	private static final int SEND_TIME_LIMIT_MILLIS = 5_000;
	private static final int BUFFER_LIMIT_BYTES = 2 * 1024 * 1024;
	/** Captura encerrada: o cliente consulta o estado final pela rota REST. */
	static final CloseStatus CAPTURE_ENDED = new CloseStatus(4000, "CAPTURA_ENCERRADA");

	private final UrlGuard urlGuard;
	private final JsonMapper json;

	LiveCaptureHandler(UrlGuard urlGuard, JsonMapper json) {
		this.urlGuard = urlGuard;
		this.json = json;
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession raw) {
		WebSocketSession session = new ConcurrentWebSocketSessionDecorator(raw, SEND_TIME_LIMIT_MILLIS,
				BUFFER_LIMIT_BYTES, OverflowStrategy.DROP);
		AutoCloseable watching = capture(raw).watch(new RunningCapture.Viewer() {

			@Override
			public void frame(byte[] jpeg) {
				if (!session.isOpen()) {
					return;
				}
				try {
					session.sendMessage(new BinaryMessage(jpeg));
				}
				catch (IOException | RuntimeException ex) {
					log.debug("Quadro não enviado ({})", ex.getClass().getSimpleName());
				}
			}

			@Override
			public void ended() {
				try {
					session.close(CAPTURE_ENDED);
				}
				catch (IOException ex) {
					log.debug("WebSocket da captura não fechou ({})", ex.getClass().getSimpleName());
				}
			}

		});
		raw.getAttributes().put(VIEWER_ATTRIBUTE, watching);
	}

	@Override
	protected void handleTextMessage(WebSocketSession session, TextMessage message) {
		InputEvent event = parse(message.getPayload());
		if (event != null) {
			capture(session).dispatch(event);
		}
	}

	@Override
	public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
		if (session.getAttributes().remove(VIEWER_ATTRIBUTE) instanceof AutoCloseable watching) {
			watching.close();
		}
	}

	/** Ação inválida é ignorada: o cliente não derruba a captura. */
	private InputEvent parse(String payload) {
		try {
			JsonNode node = json.readTree(payload);
			return switch (node.path("type").asString("")) {
				case "click" -> new InputEvent.Click(node.path("x").asInt(), node.path("y").asInt());
				case "scroll" -> new InputEvent.Scroll(node.path("deltaX").asInt(), node.path("deltaY").asInt());
				case "text" -> node.path("text").isString() ? new InputEvent.Text(node.path("text").asString()) : null;
				case "key" -> node.path("key").isString() ? new InputEvent.Key(node.path("key").asString()) : null;
				case "navigate" -> {
					String url = node.path("url").asString("");
					yield urlGuard.isAllowed(url) ? new InputEvent.Navigate(url) : null;
				}
				case "back" -> new InputEvent.Back();
				default -> null;
			};
		}
		catch (JacksonException ex) {
			return null;
		}
	}

	private static RunningCapture capture(WebSocketSession session) {
		return (RunningCapture) session.getAttributes().get(LiveCaptureHandshake.CAPTURE_ATTRIBUTE);
	}

}
