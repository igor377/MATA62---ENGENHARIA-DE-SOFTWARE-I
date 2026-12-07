package br.ufba.veridt.credits.internal.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.credits.internal.config.PaymentProperties;
import br.ufba.veridt.credits.internal.dto.CreditPackageResponse;
import br.ufba.veridt.credits.internal.mapper.CreditsMapper;
import br.ufba.veridt.credits.internal.repository.CreditPackageRepository;

/** Pacotes à venda (CRE-01). Na instalação com créditos por contrato (IMP-02) nada está à venda. */
@Service
public class PackageService {

	private final CreditPackageRepository packages;
	private final CreditsMapper mapper;
	private final PaymentProperties properties;

	public PackageService(CreditPackageRepository packages, CreditsMapper mapper, PaymentProperties properties) {
		this.packages = packages;
		this.mapper = mapper;
		this.properties = properties;
	}

	@Transactional(readOnly = true)
	public List<CreditPackageResponse> listActive() {
		if (properties.contract()) {
			return List.of();
		}
		return packages.findByActiveTrueOrderByPositionAsc().stream().map(mapper::toResponse).toList();
	}

}
