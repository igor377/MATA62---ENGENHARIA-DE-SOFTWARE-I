package br.ufba.veridt.shared.tenancy;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Rota que não depende de organização nem de papel (login, cadastro, dados do próprio usuário, troca de organização).
 * Declarar isso é obrigatório: uma rota sem esta anotação nem {@link RequiresPermission} é negada.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ ElementType.METHOD, ElementType.TYPE })
public @interface PermissionNotRequired {
}
