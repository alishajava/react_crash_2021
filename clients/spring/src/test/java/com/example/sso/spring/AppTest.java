package com.example.sso.spring;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.test.web.servlet.MockMvc;

/** Starts the real security configuration (no Keycloak needed: the issuer is configured manually). */
@SpringBootTest(properties = {"app.sso.acr-values=mfa", "app.sso.require-acr=mfa"})
@AutoConfigureMockMvc
@Import(AppTest.Registrations.class)
class AppTest {
    @TestConfiguration
    static class Registrations {
        @Bean InMemoryClientRegistrationRepository repo() {
            return new InMemoryClientRegistrationRepository(ClientRegistration.withRegistrationId("keycloak")
                .clientId("spring-app").clientSecret("x").scope("openid")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .authorizationUri("http://idp.test/auth").tokenUri("http://idp.test/token")
                .jwkSetUri("http://idp.test/certs").userNameAttributeName("preferred_username").build());
        }
    }

    @Autowired MockMvc mvc;

    @Test void protectedPageRedirectsToLogin() throws Exception {
        mvc.perform(get("/me")).andExpect(status().is3xxRedirection());
    }

    @Test void loginRedirectAsksForOtpStepUp() throws Exception {
        mvc.perform(get("/oauth2/authorization/keycloak")).andExpect(status().is3xxRedirection())
           .andExpect(header().string("Location",
               org.hamcrest.Matchers.allOf(
                   org.hamcrest.Matchers.containsString("acr_values=mfa"),
                   org.hamcrest.Matchers.containsString("nonce="),
                   org.hamcrest.Matchers.containsString("code_challenge_method=S256"),
                   org.hamcrest.Matchers.containsString("state="))));
    }

    @Test void adminNeedsLogin() throws Exception {
        mvc.perform(get("/admin/home")).andExpect(status().is3xxRedirection());
    }

    @Test void partnerCanUseOwnPassword() throws Exception {
        mvc.perform(post("/partner/login").param("username", "partner").param("password", "partner1234").with(csrf()))
           .andExpect(status().is3xxRedirection()).andExpect(header().string("Location", "/partner/home"));
        mvc.perform(post("/partner/login").param("username", "partner").param("password", "wrong").with(csrf()))
           .andExpect(header().string("Location", "/partner/login?error"));
    }

    @Test void partnerAreaIsClosedWithoutLogin() throws Exception {
        mvc.perform(get("/partner/home")).andExpect(status().is3xxRedirection());
    }

    /** A logged-in partner (own password) must NOT reach the employee (SSO) area. */
    @Test void partnerSessionCannotEnterEmployeeArea() throws Exception {
        org.springframework.mock.web.MockHttpSession session = new org.springframework.mock.web.MockHttpSession();
        mvc.perform(post("/partner/login").session(session).param("username", "partner").param("password", "partner1234").with(csrf()))
           .andExpect(status().is3xxRedirection());
        mvc.perform(get("/partner/home").session(session)).andExpect(status().isOk());
        for (String path : new String[] {"/me", "/admin/home"}) {
            mvc.perform(get(path).session(session)).andExpect(status().isForbidden());
        }
    }
}
