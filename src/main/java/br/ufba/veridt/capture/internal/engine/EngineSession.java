package br.ufba.veridt.capture.internal.engine;

import java.util.function.Consumer;

/**
 * Uma página aberta num navegador isolado. Os métodos podem ser chamados de qualquer thread; o motor serializa o
 * acesso ao navegador.
 */
public interface EngineSession extends AutoCloseable {

	/** Endereço aberto agora (muda com a navegação do usuário). */
	String currentUrl();

	/** Imagem PNG da página inteira. */
	byte[] screenshot();

	/** Começa a gravar em partes; retorna logo, e as partes chegam ao {@code sink}. */
	void startRecording(PartSink sink);

	/** Fecha a parte em andamento, entrega-a ao {@code sink} e para. Retorna quando a última parte foi entregue. */
	void stopRecording();

	/** Repassa uma ação do usuário ao navegador. */
	void dispatch(InputEvent event);

	/**
	 * Recebe os quadros JPEG da tela enquanto grava (CAP-07).
	 *
	 * @return chame {@code close()} para parar de receber
	 */
	AutoCloseable onFrame(Consumer<byte[]> listener);

	/** Fecha o navegador da sessão. Não lança exceção. */
	@Override
	void close();

}
