package com.cba.sdae.service;

import com.cba.sdae.model.Esteira;
import com.cba.sdae.model.Funcionario;
import com.cba.sdae.model.Sensor;
import com.cba.sdae.repository.EsteiraRepository;
import com.cba.sdae.repository.FuncionarioRepository;
import com.cba.sdae.repository.SensorRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
public class SoftDeleteTest {

    @Autowired
    private EsteiraService esteiraService;

    @Autowired
    private SensorService sensorService;

    @Autowired
    private FuncionarioService funcionarioService;

    @Autowired
    private EsteiraRepository esteiraRepository;

    @Autowired
    private SensorRepository sensorRepository;

    @Autowired
    private FuncionarioRepository funcionarioRepository;

    @Test
    @Transactional
    public void softDeleteEsteira_shouldSetExcludedData() {
        // Create test esteira
        Esteira esteira = new Esteira("Test Esteira", "Test Location", true);
        Esteira saved = esteiraService.salvar(esteira);

        // Verify it's active
        assertThat(saved.isExcluido()).isFalse();
        assertThat(saved.getExcluidoEm()).isNull();
        assertThat(saved.getExcluidoPor()).isNull();

        // Soft delete
        esteiraService.deletar(saved.getId());

        // Registros excluídos são filtrados por @Where nas consultas padrão (findById vazio)
        assertThat(esteiraRepository.findById(saved.getId())).isEmpty();

        // Verificação direta via consulta nativa para auditoria de exclusão lógica
        Esteira deleted = esteiraRepository.findByIdIncluindoExcluidos(saved.getId()).orElse(null);
        assertThat(deleted).isNotNull();
        assertThat(deleted.isExcluido()).isTrue();
        assertThat(deleted.getExcluidoEm()).isNotNull();
        assertThat(deleted.getExcluidoPor()).isNotNull();

        // Verify it's not in active list
        assertThat(esteiraService.listarTodas())
                .noneMatch(e -> e.getId().equals(saved.getId()));
    }

    @Test
    @Transactional
    public void softDeleteSensor_shouldSetExcludedData() {
        // Create test esteira and sensor
        Esteira esteira = new Esteira("Test Esteira", "Test Location", true);
        Esteira savedEsteira = esteiraService.salvar(esteira);

        Sensor sensor = new Sensor("Test Sensor", 0.0, com.cba.sdae.model.NivelRisco.NORMAL, savedEsteira);
        Sensor savedSensor = sensorService.salvar(sensor);

        // Verify it's active
        assertThat(savedSensor.isExcluido()).isFalse();
        assertThat(savedSensor.getExcluidoEm()).isNull();
        assertThat(savedSensor.getExcluidoPor()).isNull();

        // Soft delete
        sensorService.deletar(savedSensor.getId());

        // Registros excluídos são filtrados por @Where nas consultas padrão (findById vazio)
        assertThat(sensorRepository.findById(savedSensor.getId())).isEmpty();

        Sensor deleted = sensorRepository.findByIdIncluindoExcluidos(savedSensor.getId()).orElse(null);
        assertThat(deleted).isNotNull();
        assertThat(deleted.isExcluido()).isTrue();
        assertThat(deleted.getExcluidoEm()).isNotNull();
        assertThat(deleted.getExcluidoPor()).isNotNull();

        // Verify it's not in active list
        assertThat(sensorService.listarTodos())
                .noneMatch(s -> s.getId().equals(savedSensor.getId()));
    }

    @Test
    @Transactional
    public void softDeleteEsteira_shouldCascadeToSensors() {
        // Create test esteira with sensors
        Esteira esteira = new Esteira("Test Esteira", "Test Location", true);
        Esteira savedEsteira = esteiraService.salvar(esteira);

        Sensor sensor1 = new Sensor("Sensor 1", 0.0, com.cba.sdae.model.NivelRisco.NORMAL, savedEsteira);
        Sensor sensor2 = new Sensor("Sensor 2", 0.0, com.cba.sdae.model.NivelRisco.NORMAL, savedEsteira);
        sensorService.salvar(sensor1);
        sensorService.salvar(sensor2);

        // Soft delete esteira
        esteiraService.deletar(savedEsteira.getId());

        // Verify sensors were also soft-deleted in cascade (filtrados do findById padrão)
        assertThat(sensorRepository.findById(sensor1.getId())).isEmpty();
        assertThat(sensorRepository.findById(sensor2.getId())).isEmpty();

        Sensor s1 = sensorRepository.findByIdIncluindoExcluidos(sensor1.getId()).orElseThrow();
        Sensor s2 = sensorRepository.findByIdIncluindoExcluidos(sensor2.getId()).orElseThrow();
        assertThat(s1.isExcluido()).isTrue();
        assertThat(s1.getExcluidoEm()).isNotNull();
        assertThat(s2.isExcluido()).isTrue();
        assertThat(s2.getExcluidoEm()).isNotNull();
        assertThat(sensorService.listarTodos())
                .noneMatch(s -> s.getId().equals(sensor1.getId()) || s.getId().equals(sensor2.getId()));
    }

    @Test
    @Transactional
    public void softDeleteFuncionario_devePermitirRecadastroComMesmoEmailMatriculaECpf() {
        String email = "ex.operador@sdae.com.br";
        String matricula = "OP-C4-001";
        String cpf = "12345678901";

        Funcionario original = new Funcionario("Operador Original", email, "OPERADOR", "MANHA");
        original.setMatricula(matricula);
        original.setCpf(cpf);
        original.setNivelAcesso("OPERADOR");
        original.setSenha("$2a$10$abcdefghijklmnopqrstuv");
        original = funcionarioRepository.saveAndFlush(original);

        Long originalId = original.getId();
        funcionarioService.deletar(originalId);

        assertThat(funcionarioRepository.findById(originalId)).isEmpty();

        Funcionario excluido = funcionarioRepository.findByIdIncluindoExcluidos(originalId).orElseThrow();
        assertThat(excluido.isExcluido()).isTrue();
        assertThat(excluido.getMatricula()).isNull();
        assertThat(excluido.getCpf()).isNull();
        assertThat(excluido.getEmail()).endsWith("@sdae.invalid");

        // Deve permitir re-cadastrar ex-funcionário com exatamente os mesmos identificadores únicos
        Funcionario recadastro = new Funcionario("Operador Recadastrado", email, "OPERADOR", "TARDE");
        recadastro.setMatricula(matricula);
        recadastro.setCpf(cpf);
        recadastro.setNivelAcesso("OPERADOR");
        recadastro.setSenha("$2a$10$abcdefghijklmnopqrstuv");
        recadastro = funcionarioRepository.saveAndFlush(recadastro);

        assertThat(recadastro.getId()).isNotNull().isNotEqualTo(originalId);
        assertThat(funcionarioRepository.findByEmail(email)).isPresent();
    }

    @Test
    @Transactional
    public void funcionarioAtivo_naoDevePermitirDuplicidadeDeEmail() {
        String email = "ativo.duplicado@sdae.com.br";

        Funcionario f1 = new Funcionario("Ativo Um", email, "OPERADOR", "MANHA");
        f1.setMatricula("MAT-UNQ-1");
        f1.setSenha("$2a$10$abcdefghijklmnopqrstuv");
        funcionarioRepository.saveAndFlush(f1);

        Funcionario f2 = new Funcionario("Ativo Dois", email, "OPERADOR", "TARDE");
        f2.setMatricula("MAT-UNQ-2");
        f2.setSenha("$2a$10$abcdefghijklmnopqrstuv");

        assertThrows(DataIntegrityViolationException.class, () -> funcionarioRepository.saveAndFlush(f2));
    }
}
