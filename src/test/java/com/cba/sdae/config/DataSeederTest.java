package com.cba.sdae.config;

import com.cba.sdae.model.Funcionario;
import com.cba.sdae.repository.FuncionarioRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@DisplayName("Testes Unitários do DataSeeder (Segurança na Inicialização C3)")
class DataSeederTest {

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Test
    @DisplayName("Perfil prod sem ADMIN_INITIAL_PASSWORD deve falhar no boot (fail-fast)")
    void prodSemSenha_deveFalharNoBoot() {
        FuncionarioRepository repo = mock(FuncionarioRepository.class);
        when(repo.count()).thenReturn(0L);

        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");

        DataSeeder seeder = new DataSeeder(repo, passwordEncoder, env);

        assertThatThrownBy(seeder::run)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_INITIAL_PASSWORD");
        verify(repo, never()).save(any());
    }

    @Test
    @DisplayName("Perfil prod com senha fraca ('admin123' ou < 8 chars) deve falhar no boot")
    void prodComSenhaFraca_deveFalharNoBoot() {
        FuncionarioRepository repo = mock(FuncionarioRepository.class);
        when(repo.count()).thenReturn(0L);

        MockEnvironment envCurta = new MockEnvironment();
        envCurta.setActiveProfiles("prod");
        envCurta.setProperty("ADMIN_INITIAL_PASSWORD", "1234567");

        DataSeeder seederCurta = new DataSeeder(repo, passwordEncoder, envCurta);
        assertThatThrownBy(seederCurta::run).isInstanceOf(IllegalStateException.class);

        MockEnvironment envPadrao = new MockEnvironment();
        envPadrao.setActiveProfiles("prod");
        envPadrao.setProperty("ADMIN_INITIAL_PASSWORD", "admin123");

        DataSeeder seederPadrao = new DataSeeder(repo, passwordEncoder, envPadrao);
        assertThatThrownBy(seederPadrao::run).isInstanceOf(IllegalStateException.class);

        verify(repo, never()).save(any());
    }

    @Test
    @DisplayName("Perfil prod com ADMIN_INITIAL_PASSWORD forte deve criar admin com hash BCrypt")
    void prodComSenhaForte_deveCriarAdminComBCrypt() {
        FuncionarioRepository repo = mock(FuncionarioRepository.class);
        when(repo.count()).thenReturn(0L);

        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        env.setProperty("ADMIN_INITIAL_EMAIL", "admin.prod@empresa.com");
        env.setProperty("ADMIN_INITIAL_PASSWORD", "SenhaForte#2026");

        DataSeeder seeder = new DataSeeder(repo, passwordEncoder, env);
        seeder.run();

        ArgumentCaptor<Funcionario> captor = ArgumentCaptor.forClass(Funcionario.class);
        verify(repo).save(captor.capture());

        Funcionario salvo = captor.getValue();
        assertThat(salvo.getEmail()).isEqualTo("admin.prod@empresa.com");
        assertThat(salvo.getNivelAcesso()).isEqualTo("ADMINISTRADOR");
        assertThat(salvo.getSenha()).startsWith("$2");
        assertThat(passwordEncoder.matches("SenhaForte#2026", salvo.getSenha())).isTrue();
    }

    @Test
    @DisplayName("Perfil dev sem ADMIN_INITIAL_PASSWORD deve gerar senha aleatória forte (nunca admin123)")
    void devSemSenha_deveGerarSenhaAleatoriaForte() {
        FuncionarioRepository repo = mock(FuncionarioRepository.class);
        when(repo.count()).thenReturn(0L);

        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");

        DataSeeder seeder = new DataSeeder(repo, passwordEncoder, env);
        seeder.run();

        ArgumentCaptor<Funcionario> captor = ArgumentCaptor.forClass(Funcionario.class);
        verify(repo).save(captor.capture());

        Funcionario salvo = captor.getValue();
        assertThat(salvo.getSenha()).startsWith("$2");
        assertThat(passwordEncoder.matches("admin123", salvo.getSenha())).isFalse();
    }
}
