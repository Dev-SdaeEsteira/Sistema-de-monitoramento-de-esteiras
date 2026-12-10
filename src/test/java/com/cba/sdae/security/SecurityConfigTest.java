package com.cba.sdae.security;

import com.cba.sdae.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class SecurityConfigTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    public void publicEndpoints_shouldBeAccessibleWithoutAuth() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().is3xxRedirection());

        mockMvc.perform(get("/welcome"))
                .andExpect(status().isOk());
        
        mockMvc.perform(get("/login"))
                .andExpect(status().isOk());
        
        mockMvc.perform(get("/cadastro"))
                .andExpect(status().isOk());
    }

    @Test
    public void adminEndpoints_shouldRequireAdminRole() throws Exception {
        mockMvc.perform(get("/admin"))
                .andExpect(status().isFound()); // Redirect to login
        
        mockMvc.perform(get("/admin/esteiras"))
                .andExpect(status().isFound());
    }

    @Test
    @WithMockUser(roles = "OPERADOR")
    public void adminEndpoints_shouldBlockOperatorRole() throws Exception {
        mockMvc.perform(get("/admin"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ADMINISTRADOR")
    public void adminEndpoints_shouldAllowAdminRole() throws Exception {
        mockMvc.perform(get("/admin"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "ENGENHEIRO")
    public void adminEndpoints_shouldBlockEngineerRole() throws Exception {
        mockMvc.perform(get("/admin"))
                .andExpect(status().isForbidden());
    }

    @Test
    public void apiEndpoints_shouldRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/esteiras"))
                .andExpect(status().isFound()); // Redirect to login
        
        mockMvc.perform(get("/api/sensores"))
                .andExpect(status().isFound());
    }

    @Test
    @WithMockUser(roles = "OPERADOR")
    public void apiReadEndpoints_shouldAllowAnyAuthenticatedUser() throws Exception {
        mockMvc.perform(get("/api/esteiras"))
                .andExpect(status().isOk());
        
        mockMvc.perform(get("/api/sensores"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPERADOR")
    public void apiWriteEndpoints_shouldBlockOperatorRole() throws Exception {
        mockMvc.perform(post("/api/esteiras")
                .with(csrf())
                .contentType("application/json")
                .content("{\"nome\":\"Test\",\"localizacao\":\"Test\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ENGENHEIRO")
    public void apiWriteEndpoints_shouldAllowEngineerRole() throws Exception {
        mockMvc.perform(post("/api/esteiras")
                .with(csrf())
                .contentType("application/json")
                .content("{\"nome\":\"Test Esteira Completa\",\"localizacao\":\"Localização Teste Completa\"}"))
                .andExpect(status().isCreated()); // Should not be forbidden
    }

    @Test
    @WithMockUser(roles = "ADMINISTRADOR")
    public void apiWriteEndpoints_shouldAllowAdminRole() throws Exception {
        mockMvc.perform(post("/api/esteiras")
                .with(csrf())
                .contentType("application/json")
                .content("{\"nome\":\"Test Esteira Completa\",\"localizacao\":\"Localização Teste Completa\"}"))
                .andExpect(status().isCreated()); // Should not be forbidden
    }

    @Test
    @WithMockUser(roles = "ENGENHEIRO")
    public void funcionariosApi_shouldBlockEngineerRole() throws Exception {
        mockMvc.perform(get("/api/funcionarios"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ADMINISTRADOR")
    public void funcionariosApi_shouldAllowAdminRole() throws Exception {
        mockMvc.perform(get("/api/funcionarios"))
                .andExpect(status().isOk());
    }

    @Test
    public void testEndpoints_shouldRequireAuthenticationEvenInTestProfile() throws Exception {
        mockMvc.perform(post("/api/test/sensores/1/comando/STOP"))
                .andExpect(status().isFound());
    }

    @Test
    @WithMockUser(roles = "OPERADOR")
    public void testEndpoints_shouldBlockOperatorRole() throws Exception {
        mockMvc.perform(post("/api/test/sensores/1/comando/STOP"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ENGENHEIRO")
    public void testEndpoints_shouldAllowEngineerInTestProfile() throws Exception {
        mockMvc.perform(post("/api/test/sensores/999999/comando/STOP"))
                .andExpect(status().isNotFound());
    }

    @Test
    public void cadastroSalvar_shouldRequireAdminRole() throws Exception {
        mockMvc.perform(post("/cadastro/salvar")
                        .with(csrf())
                        .param("nome", "Anonimo")
                        .param("email", "anonimo.m1@sdae.com.br")
                        .param("matricula", "ANONM1")
                        .param("cargo", "OPERADOR")
                        .param("turno", "MANHA")
                        .param("senha", "SenhaForte123"))
                .andExpect(status().isFound());
    }

    @Test
    @WithMockUser(roles = "OPERADOR")
    public void cadastroSalvar_shouldBlockOperatorRole() throws Exception {
        mockMvc.perform(post("/cadastro/salvar")
                        .with(csrf())
                        .param("nome", "Operador")
                        .param("email", "op.bloqueado@sdae.com.br")
                        .param("matricula", "OPBLOQ1")
                        .param("cargo", "OPERADOR")
                        .param("turno", "MANHA")
                        .param("senha", "SenhaForte123"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ENGENHEIRO")
    public void cadastroSalvar_shouldBlockEngineerRole() throws Exception {
        mockMvc.perform(post("/cadastro/salvar")
                        .with(csrf())
                        .param("nome", "Engenheiro")
                        .param("email", "eng.bloqueado@sdae.com.br")
                        .param("matricula", "ENGBLOQ1")
                        .param("cargo", "OPERADOR")
                        .param("turno", "MANHA")
                        .param("senha", "SenhaForte123"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ADMINISTRADOR")
    public void cadastroSalvar_shouldAllowAdminRole() throws Exception {
        mockMvc.perform(post("/cadastro/salvar")
                        .with(csrf())
                        .param("nome", "Operador M1")
                        .param("email", "op.m1.valido@sdae.com.br")
                        .param("matricula", "OPM1VALIDO")
                        .param("cargo", "OPERADOR")
                        .param("turno", "MANHA")
                        .param("senha", "SenhaForte123"))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/login?cadastro=true"));
    }

    @Test
    @WithMockUser(roles = "OPERADOR")
    public void apiAdminAndOperations_shouldBlockOperatorRole() throws Exception {
        mockMvc.perform(delete("/api/alertas/999999").with(csrf()))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/sensores/1/rotacionar-api-key").with(csrf()))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/esteiras/1/manutencao").with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ENGENHEIRO")
    public void apiDeleteAlerta_shouldAllowEngineerRole() throws Exception {
        mockMvc.perform(delete("/api/alertas/999999").with(csrf()))
                .andExpect(status().isNotFound());
    }
}
