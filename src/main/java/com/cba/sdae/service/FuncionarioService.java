package com.cba.sdae.service;

import com.cba.sdae.model.Funcionario;
import com.cba.sdae.repository.FuncionarioRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Service
public class FuncionarioService {

    private final FuncionarioRepository funcionarioRepository;
    private final AuditoriaService auditoriaService;

    public FuncionarioService(FuncionarioRepository funcionarioRepository, AuditoriaService auditoriaService) {
        this.funcionarioRepository = funcionarioRepository;
        this.auditoriaService = auditoriaService;
    }

    public List<Funcionario> listarTodos() {
        return funcionarioRepository.findAll();
    }

    public Optional<Funcionario> buscarPorId(Long id) {
        return funcionarioRepository.findById(id);
    }

    // Busca pelo e-mail — usado para mostrar o nome do usuário logado no dashboard
    public Optional<Funcionario> buscarPorEmail(String email) {
        return funcionarioRepository.findByEmail(email);
    }

    /** Busca por e-mail ou matrícula (identificador usado no login). */
    public Optional<Funcionario> buscarPorLogin(String login) {
        if (login == null || login.isBlank()) return Optional.empty();
        return funcionarioRepository.findByEmail(login.trim())
                .or(() -> funcionarioRepository.findByMatricula(login.trim().toUpperCase()));
    }

    public boolean existePorEmail(String email) {
        return email != null && funcionarioRepository.existsByEmail(email);
    }

    public boolean existePorMatricula(String matricula) {
        return matricula != null && funcionarioRepository.existsByMatricula(matricula.toUpperCase());
    }

    /** true se o e-mail pertence a um funcionário excluído (soft-delete). */
    public boolean existeExcluidoPorEmail(String email) {
        return email != null && funcionarioRepository.countExcluidosPorEmail(email.trim()) > 0;
    }

    /** true se a matrícula pertence a um funcionário excluído (soft-delete). */
    public boolean existeExcluidoPorMatricula(String matricula) {
        return matricula != null
                && funcionarioRepository.countExcluidosPorMatricula(matricula.trim().toUpperCase()) > 0;
    }

    /** true se o CPF pertence a um funcionário excluído (soft-delete). */
    public boolean existeExcluidoPorCpf(String cpf) {
        return cpf != null && funcionarioRepository.countExcluidosPorCpf(cpf) > 0;
    }

    public Optional<Funcionario> buscarPorMatricula(String matricula) {
        if (matricula == null) return Optional.empty();
        return funcionarioRepository.findByMatricula(matricula.trim().toUpperCase());
    }

    public Optional<Funcionario> buscarPorCpf(String cpf) {
        if (cpf == null) return Optional.empty();
        return funcionarioRepository.findByCpf(cpf);
    }

    public long contarPorCargo(String cargo) {
        return funcionarioRepository.countByCargo(cargo);
    }

    public long contarPorNivelAcesso(String nivelAcesso) {
        return funcionarioRepository.countByNivelAcesso(nivelAcesso);
    }

    @Transactional
    public Funcionario salvar(Funcionario funcionario) {
        boolean isNova = funcionario.getId() == null;
        Funcionario salva = funcionarioRepository.save(funcionario);
        
        // Registrar auditoria
        String usuario = getUsuarioAtual();
        String acao = isNova ? "CRIAR" : "ATUALIZAR";
        String detalhes = String.format("Nome: %s, Email: %s, Nível: %s", 
            salva.getNome(), salva.getEmail(), salva.getNivelAcesso());
        auditoriaService.registrar(acao, "FUNCIONARIO", salva.getId(), usuario, detalhes);
        
        return salva;
    }

    @Transactional
    public void deletar(Long id) {
        buscarPorId(id).ifPresent(f -> {
            String usuario = getUsuarioAtual();
            boolean mesmoUsuario = (f.getEmail() != null && f.getEmail().equalsIgnoreCase(usuario))
                    || (f.getMatricula() != null && f.getMatricula().equalsIgnoreCase(usuario));
            if (mesmoUsuario) {
                throw new IllegalArgumentException("Você não pode excluir sua própria conta enquanto está logado.");
            }
            if ("ADMINISTRADOR".equalsIgnoreCase(f.getNivelAcesso())
                    && funcionarioRepository.countByNivelAcesso("ADMINISTRADOR") <= 1) {
                throw new IllegalArgumentException("Não é possível excluir o último administrador.");
            }

            String nomeOriginal = f.getNome();
            String emailOriginal = f.getEmail();
            String matriculaOriginal = f.getMatricula();
            String nivelOriginal = f.getNivelAcesso();
            String emailAnonimizado = "excluido." + id + "." + System.currentTimeMillis() + "@sdae.invalid";

            funcionarioRepository.marcarComoExcluido(id, LocalDateTime.now(), usuario, emailAnonimizado);

            // Registrar auditoria preservando os identificadores originais
            String detalhes = String.format("Nome: %s, Email: %s, Matrícula: %s, Nível: %s",
                    nomeOriginal, emailOriginal, matriculaOriginal != null ? matriculaOriginal : "—", nivelOriginal);
            auditoriaService.registrar("EXCLUIR", "FUNCIONARIO", id, usuario, detalhes);
        });
    }

    private String getUsuarioAtual() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated()) {
            return auth.getName();
        }
        return "sistema";
    }
}