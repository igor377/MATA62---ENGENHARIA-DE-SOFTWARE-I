package br.ufba.veridt.records.internal.report;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.stereotype.Component;

/**
 * Escreve o relatório do registro em PDF (REC-04, P8), com os campos do Apêndice A: título, ID do relatório, usuário,
 * CPF, ID do registro, início, fim, duração, imagens capturadas, site e URL navegada, nome e tamanho de cada arquivo.
 * Acrescenta o SHA-256 de cada arquivo e a ancoragem (ADR-0005, itens 5 e 7). Horários em Brasília.
 */
@Component
public class ReportPdfWriter {

	static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");

	private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss", Locale.ROOT)
		.withZone(ZONE);

	private static final float MARGIN = 50;

	private static final float SIZE = 9.5f;

	private static final float LEADING = 13;

	public byte[] write(ReportData data) {
		try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			PDDocumentInformation info = document.getDocumentInformation();
			info.setTitle("Relatório do registro " + data.recordNumber());
			info.setProducer("Veridt");
			new Writer(document).write(data);
			document.save(output);
			return output.toByteArray();
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Falha ao gerar o relatório", ex);
		}
	}

	static String formatCpf(String cpf) {
		if (cpf == null || cpf.length() != 11) {
			return "não informado";
		}
		return cpf.substring(0, 3) + "." + cpf.substring(3, 6) + "." + cpf.substring(6, 9) + "-" + cpf.substring(9);
	}

	static String formatDuration(Instant start, Instant end) {
		if (start == null || end == null) {
			return "-";
		}
		Duration duration = Duration.between(start, end);
		return "%02d:%02d:%02d".formatted(duration.toHours(), duration.toMinutesPart(), duration.toSecondsPart());
	}

	static String formatSize(long bytes) {
		return String.format(Locale.ROOT, "%,d bytes", bytes).replace(',', '.');
	}

	static String time(Instant instant) {
		return instant == null ? "-" : DATE_TIME.format(instant) + " (Brasília)";
	}

	/** Escreve linha a linha, quebrando o texto e as páginas. */
	private static final class Writer {

		private final PDDocument document;
		private final PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
		private final PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
		private final PDType1Font mono = new PDType1Font(Standard14Fonts.FontName.COURIER);
		private PDPageContentStream content;
		private float y;

		Writer(PDDocument document) {
			this.document = document;
		}

		void write(ReportData data) throws IOException {
			newPage();
			line(bold, 15, "Relatório do registro de conteúdo");
			line(regular, SIZE, "Veridt - evidência digital verificável");
			gap();
			field("Título", data.title());
			field("ID do relatório", data.reportId().toString());
			field("ID do registro", data.recordId() + " (número " + data.recordNumber() + ")");
			field("Usuário responsável", data.responsibleName());
			field("CPF", formatCpf(data.responsibleCpf()));
			field("Situação", data.status());
			field("Site", data.url());
			field("Data/hora início", time(data.startedAt()));
			field("Data/hora fim", time(data.finishedAt()));
			field("Duração", formatDuration(data.startedAt(), data.finishedAt()));
			field("Imagens capturadas", String.valueOf(data.imageCount()));
			field("Vídeos (partes)", String.valueOf(data.videoCount()));
			gap();
			line(bold, 11, "Arquivos gerados pelo sistema");
			for (ReportData.File file : data.files()) {
				gap();
				field("Arquivo", file.position() + ". " + file.name() + " (" + file.kind() + ")");
				field("Tamanho", formatSize(file.sizeBytes()));
				field(file.kind().equals("IMAGEM") ? "Site da imagem" : "URL navegada",
						file.pageUrl() == null ? "-" : file.pageUrl());
				field("Capturado em", time(file.capturedAt()));
				monoField("SHA-256", file.sha256());
			}
			gap();
			line(bold, 11, "Ancoragem externa (prova de integridade e de momento)");
			monoField("SHA-256 do manifesto", data.manifestSha256());
			field("Carimbo do tempo", time(data.timestampedAt()));
			field("Autoridade de carimbo", data.timestampAuthority());
			field("Ancorado em", time(data.anchoredAt()));
			field("Instalação", data.installation() + ", versão " + data.softwareVersion());
			gap();
			paragraph("O arquivo ZIP deste registro traz o manifesto carimbado, o carimbo do tempo (RFC 3161), a "
					+ "declaração assinada pela Veridt e os certificados, com as instruções em VERIFICAR.md para "
					+ "conferir a integridade sem acesso ao Veridt.");
			content.close();
		}

		private void field(String label, String value) throws IOException {
			wrap(label + ": ", value, regular);
		}

		private void monoField(String label, String value) throws IOException {
			wrap(label + ": ", value, mono);
		}

		private void paragraph(String text) throws IOException {
			wrap("", text, regular);
		}

		/** Rótulo em negrito e valor quebrado na largura da página. */
		private void wrap(String label, String value, PDType1Font font) throws IOException {
			float width = PDRectangle.A4.getWidth() - 2 * MARGIN;
			String safeLabel = safe(bold, label);
			float labelWidth = bold.getStringWidth(safeLabel) / 1000 * SIZE;
			List<String> lines = split(safe(font, value == null ? "-" : value), font, width - labelWidth);
			for (int i = 0; i < lines.size(); i++) {
				ensureSpace();
				content.beginText();
				content.newLineAtOffset(MARGIN, y);
				if (i == 0 && !safeLabel.isEmpty()) {
					content.setFont(bold, SIZE);
					content.showText(safeLabel);
				}
				else if (!safeLabel.isEmpty()) {
					content.newLineAtOffset(labelWidth, 0);
				}
				content.setFont(font, SIZE);
				content.showText(lines.get(i));
				content.endText();
				y -= LEADING;
			}
		}

		private List<String> split(String text, PDType1Font font, float width) throws IOException {
			List<String> lines = new ArrayList<>();
			StringBuilder current = new StringBuilder();
			for (int i = 0; i < text.length(); i++) {
				current.append(text.charAt(i));
				if (font.getStringWidth(current.toString()) / 1000 * SIZE > width) {
					int cut = current.lastIndexOf(" ");
					if (cut <= 0) {
						cut = current.length() - 1;
					}
					lines.add(current.substring(0, cut));
					current = new StringBuilder(current.substring(cut).stripLeading());
				}
			}
			lines.add(current.toString());
			return lines;
		}

		private void line(PDType1Font font, float size, String text) throws IOException {
			ensureSpace();
			content.beginText();
			content.setFont(font, size);
			content.newLineAtOffset(MARGIN, y);
			content.showText(safe(font, text));
			content.endText();
			y -= size + 6;
		}

		private void gap() {
			y -= LEADING / 2;
		}

		private void ensureSpace() throws IOException {
			if (y < MARGIN) {
				content.close();
				newPage();
			}
		}

		private void newPage() throws IOException {
			PDPage page = new PDPage(PDRectangle.A4);
			document.addPage(page);
			content = new PDPageContentStream(document, page);
			y = PDRectangle.A4.getHeight() - MARGIN;
		}

		/** As fontes padrão do PDF não têm todo caractere: o que não existe nelas vira "?". */
		private static String safe(PDType1Font font, String text) {
			StringBuilder result = new StringBuilder(text.length());
			text.codePoints().forEach(codePoint -> {
				String character = Character.isISOControl(codePoint) ? " " : Character.toString(codePoint);
				try {
					font.encode(character);
					result.append(character);
				}
				catch (IllegalArgumentException | IOException ex) {
					result.append('?');
				}
			});
			return result.toString();
		}

	}

}
