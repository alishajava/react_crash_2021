package com.example.sso.spring;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;

@Configuration
public class SecurityConfig {

    /** Partners (not employees) log in with their own id/password here. Employees use /oauth2/... only. */
    @Bean
    @Order(1)
    SecurityFilterChain partnerChain(HttpSecurity http) throws Exception {
        http.antMatcher("/partner/**")
            .authorizeRequests(a -> a.antMatchers("/partner/login").permitAll().anyRequest().hasRole("PARTNER"))
            .formLogin(f -> f.loginPage("/partner/login").loginProcessingUrl("/partner/login")
                    .defaultSuccessUrl("/partner/home", true).failureUrl("/partner/login?error"))
            .logout(l -> l.logoutUrl("/partner/logout").logoutSuccessUrl("/partner/login?logout"));
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain employeeChain(HttpSecurity http, ClientRegistrationRepository repo,
                                      SsoProperties props) throws Exception {
        OidcClientInitiatedLogoutSuccessHandler logout = new OidcClientInitiatedLogoutSuccessHandler(repo);
        logout.setPostLogoutRedirectUri(props.getPostLogoutUri());   // must be registered in Keycloak

        http
            .authorizeRequests(a -> a
                .antMatchers("/", "/error", "/healthz").permitAll()
                // group based access, same idea as ACCESS_RULES in the Node server
                .antMatchers("/admin/**").access("hasAuthority('" + SsoOidcUserService.SSO_LOGIN + "') and hasRole('Admins')")
                // Only a real SSO (OIDC) login counts. A partner who logged in with an own password
                // is "authenticated" too, but has no SSO_LOGIN authority -> 403, never let in.
                .anyRequest().hasAuthority(SsoOidcUserService.SSO_LOGIN))
            .oauth2Login(o -> o
                .authorizationEndpoint(e -> e.authorizationRequestResolver(
                        new AcrAuthorizationRequestResolver(repo, props.getAcrValues())))
                .userInfoEndpoint(u -> u.oidcUserService(new SsoOidcUserService(props)))
                .failureUrl("/?sso=denied"))
            // POST /logout (CSRF protected) ends this app AND the Keycloak session (integrated logout)
            .logout(l -> l.logoutSuccessHandler(logout))
            .addFilterAfter(new SessionLimitFilter(props.getAbsoluteTimeoutMinutes()),
                    AnonymousAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    UserDetailsService partnerUsers(PasswordEncoder encoder) {
        // DEMO ONLY: replace with your partner account DB (hashed passwords)
        return new InMemoryUserDetailsManager(
                User.withUsername("partner").password(encoder.encode("partner1234")).roles("PARTNER").build());
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
