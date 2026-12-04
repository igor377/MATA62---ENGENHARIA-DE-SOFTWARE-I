package br.ufba.veridt.shared.tenancy;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;

import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestMapping;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;

/**
 * Toda rota declara a permissão que exige ou que não exige nenhuma (ADR-0003). O interceptor já nega as que esquecem;
 * este teste aponta quais são antes de chegarem ao usuário.
 */
class PermissionCoverageTests {

	private static final DescribedPredicate<JavaMethod> DECLARA_PERMISSAO = DescribedPredicate.describe(
			"declarar @RequiresPermission ou @PermissionNotRequired (no método ou na classe)",
			method -> method.isAnnotatedWith(RequiresPermission.class)
					|| method.isAnnotatedWith(PermissionNotRequired.class)
					|| method.getOwner().isAnnotatedWith(RequiresPermission.class)
					|| method.getOwner().isAnnotatedWith(PermissionNotRequired.class));

	@Test
	void todaRotaDeclaraSuaPermissao() {
		JavaClasses classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
			.importPackages("br.ufba.veridt");

		methods().that()
			.areMetaAnnotatedWith(RequestMapping.class)
			.should(ArchCondition.from(DECLARA_PERMISSAO))
			.check(classes);
	}

}
