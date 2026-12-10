package com.cba.sdae.config;

import com.cba.sdae.model.Funcionario;
import com.cba.sdae.repository.FuncionarioRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * Inicialização mínima do banco.
 *
 * NÃO insere esteiras, sensores, alertas nem usuários de exemplo — todos os
 * dados operacionais devem ser cadastrados manualmente pelo sistema.
 *
 * Faz apenas duas coisas:
 *  1. Se a tabela de funcionários estiver TOTALMENTE vazia, cria um único
 *     administrador inicial — sem ele ninguém conseguiria entrar no sistema
 *     para cadastrar o restante. Em produção exige ADMIN_INITIAL_PASSWORD configurada.
 *  2. Converte para BCrypt qualquer senha legada gravada em texto puro.
 */
@Component
public class DataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final FuncionarioRepository funcionarioRepository;
    private final PasswordEncoder       passwordEncoder;
    private final Environment           environment;

    public DataSeeder(FuncionarioRepository funcionarioRepository,
                      PasswordEncoder passwordEncoder,
                      Environment environment) {
        this.funcionarioRepository = funcionarioRepository;
        this.passwordEncoder       = passwordEncoder;
        this.environment           = environment;
    }

    @Override
    public void run(String... args) {
        if (funcionarioRepository.count() == 0) {
            String emailInicial = environment.getProperty("ADMIN_INITIAL_EMAIL");
            if (emailInicial == null || emailInicial.isBlank()) {
                emailInicial = "admin@sdae.com.br";
            }

            boolean isProdOuDesconhecido = environment.acceptsProfiles(Profiles.of("prod"))
                    || !environment.acceptsProfiles(Profiles.of("dev", "test"));

            String senhaInicial = environment.getProperty("ADMIN_INITIAL_PASSWORD");
            if (isProdOuDesconhecido) {
                if (senhaInicial == null || senhaInicial.isBlank()
                        || senhaInicial.trim().length() < 8
                        || "admin123".equalsIgnoreCase(senhaInicial.trim())) {
                    throw new IllegalStateException(
                            "Configuração obrigatória ausente ou insegura em produção: "
                                    + "defina ADMIN_INITIAL_PASSWORD com no mínimo 8 caracteres antes de iniciar.");
                }
                senhaInicial = senhaInicial.trim();
            } else if (senhaInicial == null || senhaInicial.isBlank()) {
                senhaInicial = gerarSenhaAleatoriaForte();
                if (!environment.acceptsProfiles(Profiles.of("test"))) {
                    log.warn("AVISO DE SEGURANÇA (dev): Nenhuma ADMIN_INITIAL_PASSWORD definida. "
                                    + "Senha temporária gerada para '{}': {} (altere imediatamente ou configure a variável de ambiente).",
                            emailInicial.trim(), senhaInicial);
                }
            } else {
                senhaInicial = senhaInicial.trim();
            }

            log.info("Nenhum funcionário cadastrado — criando administrador inicial ({}).", emailInicial.trim());
            Funcionario admin = new Funcionario("Administrador", emailInicial.trim(), "ADMINISTRADOR", "MANHA");
            admin.setMatricula("ADMIN001");
            admin.setNivelAcesso("ADMINISTRADOR");
            admin.setDepartamento("TI");
            admin.setSenha(passwordEncoder.encode(senhaInicial));
            funcionarioRepository.save(admin);
            return;
        }

        // Converte qualquer senha que esteja em texto puro para BCrypt
        funcionarioRepository.findAll().forEach(func -> {
            if (func.getSenha() != null && !func.getSenha().startsWith("$2")) {
                func.setSenha(passwordEncoder.encode(func.getSenha()));
                funcionarioRepository.save(func);
                log.info("Senha em texto puro do usuário '{}' foi convertida automaticamente para BCrypt.", func.getEmail());
            }
        });
    }

    private static String gerarSenhaAleatoriaForte() {
        byte[] bytes = new byte[12];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
