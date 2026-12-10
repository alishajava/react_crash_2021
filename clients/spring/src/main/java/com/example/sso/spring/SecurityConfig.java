package com.example.sso.spring;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;

@Configuration
public class SecurityConfig {

    /**
     * app.partner.login-mode=form (default): partners log in with this app's own id/password.
     * Employees use /oauth2/... (new Keycloak) only.
     */
    @Bean
    @Order(1)
    @ConditionalOnProperty(name = "app.partner.login-mode", havingValue = "form", matchIfMissing = true)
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
                                      SsoProperties props, PartnerProperties partner) throws Exception {
        partner.validate();
        checkRegistrations(repo, props, partner);
        // logs out of the provider the user came from (new Keycloak, or the existing SSO for partners)
        OidcClientInitiatedLogoutSuccessHandler logout = new OidcClientInitiatedLogoutSuccessHandler(repo);
        logout.setPostLogoutRedirectUri(props.getPostLogoutUri());   // must be registered in each provider

        // Not logged in: /partner/** goes to the existing SSO (sso mode), everything else to the new Keycloak.
        // (With two providers Spring would otherwise show its own provider-choice page.)
        http.exceptionHandling(e -> {
            if (partner.isSso()) {
                e.defaultAuthenticationEntryPointFor(
                    new LoginUrlAuthenticationEntryPoint("/oauth2/authorization/" + partner.getRegistrationId()),
                    new AntPathRequestMatcher("/partner/**"));
            }
            e.defaultAuthenticationEntryPointFor(
                new LoginUrlAuthenticationEntryPoint("/oauth2/authorization/" + props.getRegistrationId()),
                AnyRequestMatcher.INSTANCE);
        });

        http
            .authorizeRequests(a -> a
                .antMatchers("/", "/error", "/healthz").permitAll()
                // sso mode: only partners who came through the existing SSO (an employee group that happens to be
                // called PARTNER in Keycloak still has no PARTNER_SSO_LOGIN)
                .antMatchers("/partner/**").hasAuthority(SsoOidcUserService.PARTNER_SSO_LOGIN)
                // group based access, same idea as ACCESS_RULES in the Node server
                .antMatchers("/admin/**").access("hasAuthority('" + SsoOidcUserService.SSO_LOGIN + "') and hasRole('Admins')")
                // Only a real SSO (OIDC) login counts. A partner who logged in with an own password
                // is "authenticated" too, but has no SSO_LOGIN authority -> 403, never let in.
                .anyRequest().hasAuthority(SsoOidcUserService.SSO_LOGIN))
            .oauth2Login(o -> o
                // our own entry points (above) pick the provider; "/" also turns off Spring's generated
                // provider-choice / error page, which crashed on "/?sso=denied"
                .loginPage("/")
                .authorizationEndpoint(e -> e.authorizationRequestResolver(
                        new AcrAuthorizationRequestResolver(repo, props.getAcrValues(), props.getRegistrationId(),
                            partner.isPkce() ? java.util.Collections.<String>emptySet()
                                             : java.util.Collections.singleton(partner.getRegistrationId()))))
                .userInfoEndpoint(u -> u
                    .oidcUserService(new SsoOidcUserService(props, partner))      // OIDC: new Keycloak (+ OIDC partner SSO)
                    .userService(new PartnerOAuth2UserService(partner)))           // plain OAuth2: existing partner SSO only
                // log WHY (refused partner, bad token, SSO unreachable...) - the user only sees "Login refused"
                .failureHandler((req, res, ex) -> {
                    String why = ex instanceof org.springframework.security.oauth2.core.OAuth2AuthenticationException
                        ? String.valueOf(((org.springframework.security.oauth2.core.OAuth2AuthenticationException) ex).getError())
                        : ex.getClass().getSimpleName();
                    org.slf4j.LoggerFactory.getLogger(SecurityConfig.class).warn("[sso] login failed: {} ({})", why, ex.getMessage());
                    res.sendRedirect(req.getContextPath() + "/?sso=denied");
                }))
            // POST /logout (CSRF protected) ends this app AND the Keycloak session (integrated logout)
            .logout(l -> l.logoutSuccessHandler((req, res, auth) -> {
                // plain OAuth2 partner SSO has no standard logout: use its own logout URL when configured
                if (auth instanceof OAuth2AuthenticationToken
                        && partner.getRegistrationId().equals(((OAuth2AuthenticationToken) auth).getAuthorizedClientRegistrationId())
                        && !(auth.getPrincipal() instanceof OidcUser)
                        && !partner.getLogoutUrl().trim().isEmpty()) {
                    String base = ServletUriComponentsBuilder.fromContextPath(req).build().toUriString();
                    // {baseUrl} usually sits inside a query parameter -> encode it
                    String enc = java.net.URLEncoder.encode(base, "UTF-8");
                    res.sendRedirect(partner.getLogoutUrl().trim().replace("{baseUrl}", enc));
                    return;
                }
                logout.onLogoutSuccess(req, res, auth);
            }))
            .addFilterAfter(new SessionLimitFilter(props.getAbsoluteTimeoutMinutes(), props.getRegistrationId(),
                    partner.isSso() ? partner.getRegistrationId() : "-"),
                    AnonymousAuthenticationFilter.class);
        return http.build();
    }

    /** Fail at startup (not at the first login) when a registration the config refers to is missing or incomplete. */
    static void checkRegistrations(ClientRegistrationRepository repo, SsoProperties props, PartnerProperties partner) {
        if (repo.findByRegistrationId(props.getRegistrationId()) == null) {
            throw new IllegalStateException("app.sso.registration-id=" + props.getRegistrationId()
                + " has no spring.security.oauth2.client.registration." + props.getRegistrationId());
        }
        if (!partner.isSso()) return;
        ClientRegistration p = repo.findByRegistrationId(partner.getRegistrationId());
        if (p == null) {
            throw new IllegalStateException("app.partner.registration-id=" + partner.getRegistrationId()
                + " has no spring.security.oauth2.client.registration." + partner.getRegistrationId());
        }
        boolean oidc = p.getScopes().contains("openid");
        String userInfo = p.getProviderDetails().getUserInfoEndpoint().getUri();
        if (!oidc && !partner.isJwtUserSource() && (userInfo == null || userInfo.trim().isEmpty())) {
            throw new IllegalStateException("app.partner.user-source=userinfo needs the partner SSO's user-info-uri"
                + " (spring.security.oauth2.client.provider." + partner.getRegistrationId() + ".user-info-uri), or use user-source=jwt");
        }
    }

    @Bean
    @ConditionalOnProperty(name = "app.partner.login-mode", havingValue = "form", matchIfMissing = true)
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
