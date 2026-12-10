package com.cba.sdae.controller;

import com.cba.sdae.model.Funcionario;
import com.cba.sdae.service.FuncionarioService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
@RequestMapping("/cadastro")
public class CadastroController {

    private final FuncionarioService funcionarioService;
    private final PasswordEncoder passwordEncoder;

    public CadastroController(FuncionarioService funcionarioService,
                              PasswordEncoder passwordEncoder) {
        this.funcionarioService = funcionarioService;
        this.passwordEncoder = passwordEncoder;
    }

    @GetMapping
    public String exibir(
            @RequestParam(required = false) String sucesso,
            @RequestParam(required = false) String erro,
            Model model) {

        if (sucesso != null)
            model.addAttribute("sucesso", "Cadastro realizado! Faça login para continuar.");
        if (erro != null) {
            String msg = switch (erro) {
                case "desativado" -> "Este e-mail ou matrícula pertence a um cadastro desativado. "
                        + "Peça a um administrador para reativá-lo.";
                case "senha"      -> "A senha deve ter pelo menos 6 caracteres.";
                case "falha"      -> "Não foi possível concluir o cadastro. Verifique os dados e tente novamente.";
                default           -> "E-mail ou matrícula já cadastrados.";
            };
            model.addAttribute("erro", msg);
        }

        return "login/cadastro";
    }

    @PostMapping("/salvar")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public String salvar(
            @RequestParam String nome,
            @RequestParam(required = false) String sobrenome,
            @RequestParam String email,
            @RequestParam String matricula,
            // CORRIGIDO (S7): "nivelAcesso" deixou de vir do formulário público.
            // O cadastro público sempre cria um OPERADOR; qualquer promoção de
            // nível de acesso passa a exigir um ADMINISTRADOR autenticado
            // usando a tela /admin (FuncionarioController), nunca o próprio
            // usuário se autodeclarando.
            @RequestParam String cargo,
            @RequestParam String turno,
            @RequestParam(required = false) String departamento,
            @RequestParam String senha) {

        if (senha == null || senha.length() < 6)
            return "redirect:/cadastro?erro=senha";

        email = email.trim();
        matricula = matricula.trim();

        if (funcionarioService.existePorEmail(email))
            return "redirect:/cadastro?erro=duplicado";
        if (funcionarioService.existePorMatricula(matricula))
            return "redirect:/cadastro?erro=duplicado";

        // Funcionários excluídos (soft-delete) não aparecem nas buscas acima,
        // mas continuam ocupando e-mail/matrícula no banco (UNIQUE). Antes isso
        // estourava no save e caía no catch com a mensagem genérica.
        // Por segurança, o autocadastro público NÃO reativa a conta — quem
        // excluiu foi um administrador, então só ele pode desfazer.
        if (funcionarioService.existeExcluidoPorEmail(email)
                || funcionarioService.existeExcluidoPorMatricula(matricula))
            return "redirect:/cadastro?erro=desativado";

        try {
            Funcionario f = new Funcionario();
            String nomeLimpo = nome != null ? nome.trim() : "";
            String sobrenomeLimpo = sobrenome != null ? sobrenome.trim() : "";
            String nomeCompleto = !sobrenomeLimpo.isBlank()
                    ? nomeLimpo + " " + sobrenomeLimpo : nomeLimpo;

            f.setNome(nomeCompleto);
            f.setEmail(email);
            f.setMatricula(matricula.toUpperCase());
            // Papel de acesso fixo — nunca aceito do cliente no autocadastro.
            f.setNivelAcesso("OPERADOR");
            f.setCargo(cargo != null ? cargo.trim().toUpperCase() : "OPERADOR");
            f.setTurno(turno != null ? turno.trim().toUpperCase() : "MANHA");
            f.setDepartamento((departamento != null && !departamento.isBlank()) ? departamento.trim() : "Geral");
            // CORRIGIDO (S2): senha gravada com BCrypt.
            f.setSenha(passwordEncoder.encode(senha));

            funcionarioService.salvar(f);
            return "redirect:/login?cadastro=true";

        } catch (Exception e) {
            return "redirect:/cadastro?erro=falha";
        }
    }
}