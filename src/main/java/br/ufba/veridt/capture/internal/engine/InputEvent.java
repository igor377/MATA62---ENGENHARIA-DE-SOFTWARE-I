package br.ufba.veridt.capture.internal.engine;

/** Ação do usuário na captura ao vivo (CAP-07), repassada ao navegador. Coordenadas na área visível. */
public sealed interface InputEvent {

	record Click(int x, int y) implements InputEvent {
	}

	record Scroll(int deltaX, int deltaY) implements InputEvent {
	}

	/** Texto digitado no elemento com foco. */
	record Text(String text) implements InputEvent {
	}

	/** Tecla especial: {@code Enter}, {@code Tab}, {@code Backspace}, {@code Escape} e as setas. */
	record Key(String key) implements InputEvent {
	}

	/** Navegação pela barra de endereço; a URL já passou pelo bloqueio de SSRF. */
	record Navigate(String url) implements InputEvent {
	}

	record Back() implements InputEvent {
	}

}
