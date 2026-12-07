package br.ufba.veridt.records.internal.service;

/** Textos que acompanham o ZIP (ANC-05): como verificar sem o Veridt, ou o aviso de ancoragem pendente. */
final class EvidenceVerification {

	private EvidenceVerification() {
	}

	static final String PENDING = """
			Este registro ainda não foi ancorado fora da instalação (ADR-0005, item 7).

			Os arquivos e o SHA256SUMS já permitem conferir a integridade de cada arquivo, mas o carimbo do tempo e a
			assinatura da Veridt ainda não existem. Exporte o ZIP de novo depois da ancoragem para receber as provas e o
			relatório.
			""";

	static final String INSTRUCTIONS = """
			# Como verificar esta evidência sem acesso ao Veridt

			Comandos para Linux, macOS ou Git Bash, com `sha256sum` e `openssl` 3. Rode na pasta onde o ZIP foi extraído.

			## 1. Os arquivos são os capturados

			    sha256sum -c SHA256SUMS

			Todas as linhas precisam terminar em `OK`. O `manifesto.json` lista os mesmos arquivos e hashes, e é idêntico
			ao campo `evidencia` de `ancoragem/manifesto-evidencia.json`.

			## 2. O manifesto existia no momento do carimbo (RFC 3161)

			    openssl ts -verify -token_in -in ancoragem/carimbo.tsr \\
			        -data ancoragem/manifesto-evidencia.json \\
			        -CAfile ancoragem/certificados/autoridade-carimbo.pem

			A resposta esperada é `Verification: OK`. Com uma autoridade da ICP-Brasil, use como `-CAfile` a cadeia
			oficial do ITI em vez do certificado do ZIP. Qualquer mudança em um arquivo muda o manifesto e faz o carimbo
			falhar.

			## 3. A Veridt atestou o manifesto e o carimbo

			    openssl cms -verify -binary -inform DER -in ancoragem/declaracao.p7s \\
			        -content ancoragem/declaracao.json -purpose any \\
			        -CAfile <certificado público da Veridt> -out /dev/null

			A resposta esperada é `CMS Verification successful`. Obtenha o certificado público da Veridt por um canal
			oficial dela: o `ancoragem/certificados/veridt.pem` deste ZIP serve para comparar, não para confiar.

			Depois, confira que a declaração aponta para estes arquivos:

			    sha256sum ancoragem/manifesto-evidencia.json ancoragem/carimbo.tsr

			Os dois hashes precisam ser iguais a `manifestoSha256` e `carimboSha256` de `ancoragem/declaracao.json`, que
			também traz a instalação, a versão do software, a organização e o momento do carimbo.

			## O que isso prova

			Que os arquivos não mudaram depois do momento do carimbo e que a instalação identificada pediu a ancoragem.
			Não prova, sozinho, que o software da instalação era o oficial no momento da captura (ADR-0005,
			consequências).
			""";

}
