package com.example.legacysso;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityConfigurerAdapter;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.oauth2.common.DefaultOAuth2AccessToken;
import org.springframework.security.oauth2.config.annotation.configurers.ClientDetailsServiceConfigurer;
import org.springframework.security.oauth2.config.annotation.web.configuration.AuthorizationServerConfigurerAdapter;
import org.springframework.security.oauth2.config.annotation.web.configuration.EnableAuthorizationServer;
import org.springframework.security.oauth2.config.annotation.web.configurers.AuthorizationServerEndpointsConfigurer;
import org.springframework.security.oauth2.config.annotation.web.configurers.AuthorizationServerSecurityConfigurer;
import org.springframework.security.oauth2.provider.token.TokenEnhancer;
import org.springframework.security.oauth2.provider.token.TokenEnhancerChain;
import org.springframework.security.oauth2.provider.token.store.JwtAccessTokenConverter;

/**
 * DEMO ONLY - a stand-in for the existing partner SSO, built the way the blog series builds it:
 * spring-security-oauth2 2.3.x @EnableAuthorizationServer, form login, JWT access tokens signed with an RSA key,
 * public key at /oauth/token_key, extra user fields added by a TokenEnhancer. No OIDC, no userinfo, no JWKS.
 *
 * Users:  partner1 / partner1234  (ROLE_PARTNER)      hong-old / hong1234  (ROLE_EMPLOYEE - must be refused by the app)
 * Client: spring-app-partner / dev-partner-secret-change-me-1234, redirect http://localhost:8090/login/oauth2/code/partner-sso
 *
 * signing: rsa (default) or hmac (legacy.signing=hmac, legacy.hmac-key=key - like the blog's commented-out variant)
 */
@SpringBootApplication
public class LegacySsoApplication {
    public static void main(String[] args) {
        SpringApplication.run(LegacySsoApplication.class, args);
    }

    @EnableWebSecurity
    @Configuration
    static class WebSecurity extends WebSecurityConfigurerAdapter {
        @Override
        protected void configure(HttpSecurity http) throws Exception {
            http.csrf().disable().formLogin().and().httpBasic()
                .and().logout().logoutSuccessUrl("/login?logout");
        }

        @Override
        protected void configure(AuthenticationManagerBuilder auth) throws Exception {
            auth.inMemoryAuthentication()
                .withUser("partner1").password("{noop}partner1234").roles("PARTNER").and()
                .withUser("hong-old").password("{noop}hong1234").roles("EMPLOYEE");
        }

        @Bean
        @Override
        public AuthenticationManager authenticationManagerBean() throws Exception {
            return super.authenticationManagerBean();
        }
    }

    @EnableAuthorizationServer
    @Configuration
    static class AuthServer extends AuthorizationServerConfigurerAdapter {
        private final AuthenticationManager authenticationManager;
        private final String signing;
        private final String hmacKey;

        AuthServer(AuthenticationManager authenticationManager,
                   @Value("${legacy.signing:rsa}") String signing, @Value("${legacy.hmac-key:key}") String hmacKey) {
            this.authenticationManager = authenticationManager;
            this.signing = signing;
            this.hmacKey = hmacKey;
        }

        @Override
        public void configure(AuthorizationServerSecurityConfigurer security) {
            security.tokenKeyAccess("permitAll()").checkTokenAccess("isAuthenticated()").allowFormAuthenticationForClients();
        }

        @Override
        public void configure(ClientDetailsServiceConfigurer clients) throws Exception {
            clients.inMemory()
                .withClient("spring-app-partner").secret("{noop}dev-partner-secret-change-me-1234")
                .authorizedGrantTypes("authorization_code", "refresh_token")
                .scopes("read", "write")
                .accessTokenValiditySeconds(600)
                .redirectUris("http://localhost:8090/login/oauth2/code/partner-sso")
                .autoApprove(true);
        }

        @Override
        public void configure(AuthorizationServerEndpointsConfigurer endpoints) {
            TokenEnhancerChain chain = new TokenEnhancerChain();
            chain.setTokenEnhancers(Arrays.asList(userInfoEnhancer(), jwtAccessTokenConverter()));
            endpoints.authenticationManager(authenticationManager).tokenEnhancer(chain).accessTokenConverter(jwtAccessTokenConverter());
        }

        /** like the blog's CustomTokenEnhancer: extra user fields inside the JWT */
        private TokenEnhancer userInfoEnhancer() {
            return (accessToken, authentication) -> {
                UserDetails u = (User) authentication.getPrincipal();
                Map<String, Object> info = new HashMap<>();
                boolean partner = u.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_PARTNER"));
                info.put("user_type", partner ? "PARTNER" : "EMP");
                info.put("email", partner ? u.getUsername() + "@partner.example" : "hong@corp.example");
                ((DefaultOAuth2AccessToken) accessToken).setAdditionalInformation(info);
                return accessToken;
            };
        }

        private JwtAccessTokenConverter converter;

        @Bean
        public JwtAccessTokenConverter jwtAccessTokenConverter() {
            if (converter != null) return converter;
            JwtAccessTokenConverter c = new JwtAccessTokenConverter();
            if ("hmac".equalsIgnoreCase(signing)) {
                c.setSigningKey(hmacKey);           // symmetric (blog's commented-out variant)
            } else {
                try {                               // the blog loads jwtkey.jks; a generated pair is enough for the demo
                    KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
                    g.initialize(2048);
                    KeyPair kp = g.generateKeyPair();
                    c.setKeyPair(kp);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
            try {
                c.afterPropertiesSet();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            converter = c;
            return c;
        }
    }
}
