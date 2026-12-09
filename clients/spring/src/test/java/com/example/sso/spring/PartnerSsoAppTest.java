package com.example.sso.spring;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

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

/** login-mode=sso: employees -> new Keycloak, partners -> existing SSO, no own password form. */
@SpringBootTest(properties = {"app.partner.login-mode=sso", "app.partner.allow-rule=userType:PARTNER", "app.sso.acr-values=mfa"})
@AutoConfigureMockMvc
@Import(PartnerSsoAppTest.Registrations.class)
class PartnerSsoAppTest {
    @TestConfiguration
    static class Registrations {
        private static ClientRegistration reg(String id, String host) {
            return ClientRegistration.withRegistrationId(id).clientId(id + "-client").clientSecret("x").scope("openid")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .authorizationUri("http://" + host + "/auth").tokenUri("http://" + host + "/token")
                .jwkSetUri("http://" + host + "/certs").userNameAttributeName("sub").build();
        }

        @Bean InMemoryClientRegistrationRepository repo() {
            return new InMemoryClientRegistrationRepository(reg("keycloak", "new-keycloak.test"), reg("partner-sso", "old-sso.test"));
        }
    }

    @Autowired MockMvc mvc;

    @Test void partnerAreaGoesToTheExistingSso() throws Exception {
        mvc.perform(get("/partner/home")).andExpect(status().is3xxRedirection())
           .andExpect(header().string("Location", endsWith("/oauth2/authorization/partner-sso")));
        mvc.perform(get("/oauth2/authorization/partner-sso")).andExpect(status().is3xxRedirection())
           .andExpect(header().string("Location", allOf(startsWith("http://old-sso.test/auth"),
               containsString("code_challenge_method=S256"), not(containsString("acr_values")))));
    }

    @Test void employeeAreaGoesToTheNewKeycloak() throws Exception {
        mvc.perform(get("/me")).andExpect(status().is3xxRedirection())
           .andExpect(header().string("Location", endsWith("/oauth2/authorization/keycloak")));
        mvc.perform(get("/oauth2/authorization/keycloak")).andExpect(status().is3xxRedirection())
           .andExpect(header().string("Location", allOf(startsWith("http://new-keycloak.test/auth"), containsString("acr_values=mfa"))));
    }

    @Test void ownPasswordLoginIsOffInSsoMode() throws Exception {
        mvc.perform(post("/partner/login").param("username", "partner").param("password", "partner1234").with(csrf()))
           .andExpect(status().is3xxRedirection())
           .andExpect(header().string("Location", endsWith("/oauth2/authorization/partner-sso")));
    }

    @Test void refusedLoginLandsOnAWorkingPage() throws Exception {
        mvc.perform(get("/").param("sso", "denied")).andExpect(status().isOk())
           .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(containsString("Login refused")));
    }
}
