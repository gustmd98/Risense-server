package com.risense.plan;
import com.risense.taskapi.*;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.risense.api.error.*;
import com.risense.config.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.*;
import org.springframework.core.env.MapPropertySource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

class PlanHttpTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private ProjectPlanService service;
    private final String base = "/api/projects/10";

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({ProjectPlanController.class, SecurityConfig.class, JwtConfig.class, WebConfig.class, ApiExceptionHandler.class})
    static class TestConfig {
        @Bean ProjectPlanService service() { return mock(ProjectPlanService.class); }
    }

    @BeforeEach void setup() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "app.jwt.secret", "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                "app.jwt.issuer", "risense-server", "app.cors.allowed-origins", "http://localhost:5173")));
        context.register(TestConfig.class); context.refresh();
        service = context.getBean(ProjectPlanService.class);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach void close() { if (context != null) context.close(); }

    @Test void allPlanRoutesRequireAuthentication() throws Exception {
        for(String route:List.of("/plan","/plan/check","/plan/diagnostics","/plans","/plans/1","/plans/1/changes"))
            mvc.perform(get(base+route)).andExpect(status().isUnauthorized());
        mvc.perform(post(base+"/plan/confirm").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isUnauthorized());verifyNoInteractions(service);
    }
    @Test void missingAndInvalidReviewTokensAreRejected() throws Exception {
        for(String body:List.of("{}","{\"expectedLatestVersion\":-1,\"expectedDraftHash\":\"bad\",\"acknowledgedWarningIds\":[]}"))
            mvc.perform(post(base+"/plan/confirm").with(jwt().jwt(j->j.subject("7")))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
    @Test void confirmUsesAuthenticatedUserAndReturns201() throws Exception {
        mvc.perform(post(base+"/plan/confirm").with(jwt().jwt(j->j.subject("7")))
            .contentType(MediaType.APPLICATION_JSON).content("{\"expectedLatestVersion\":0,\"expectedDraftHash\":\""+"a".repeat(64)+"\",\"acknowledgedWarningIds\":[]}"))
            .andExpect(status().isCreated());
        verify(service).confirm(eq(10L),eq(7L),any(PlanData.Confirm.class));
        mvc.perform(get(base+"/plans/3/changes").with(jwt().jwt(j->j.subject("7")))).andExpect(status().isOk());
        verify(service).changes(10L,3,2,7L);
    }
    @Test void staleDraftUsesExisting409Envelope() throws Exception {
        when(service.confirm(anyLong(),anyLong(),any())).thenThrow(new ApiException(HttpStatus.CONFLICT,"PLAN_VERSION_CONFLICT","changed"));
        mvc.perform(post(base+"/plan/confirm").with(jwt().jwt(j->j.subject("7")))
            .contentType(MediaType.APPLICATION_JSON).content("{\"expectedLatestVersion\":0,\"expectedDraftHash\":\""+"a".repeat(64)+"\",\"acknowledgedWarningIds\":[]}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_VERSION_CONFLICT"));
    }
}
