package dev.meterpay;

import java.time.*;
import java.util.*;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.web.bind.annotation.*;
import static org.springframework.http.HttpMethod.GET;

@SpringBootApplication
@EnableScheduling
@RestController
public class MeterPay {
    public static void main(String[] args) { SpringApplication.run(MeterPay.class, args); }

    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean
    InMemoryUserDetailsManager accounts(@Value("${DEMO_PASSWORD}") String acme,
            @Value("${VIEWER_PASSWORD}") String viewer, @Value("${ORBIT_PASSWORD}") String orbit) {
        var encoder = new BCryptPasswordEncoder();
        for (String password : Set.of(acme,viewer,orbit))
            if (password.length()<12 || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72)
                throw new IllegalArgumentException("Each password needs 12 characters to 72 bytes");
        return new InMemoryUserDetailsManager(
            User.withUsername("acme").password("{bcrypt}"+encoder.encode(acme)).roles("ADMIN").build(),
            User.withUsername("viewer").password("{bcrypt}"+encoder.encode(viewer)).roles("VIEWER").build(),
            User.withUsername("orbit").password("{bcrypt}"+encoder.encode(orbit)).roles("ADMIN").build());
    }

    private final SecretKey key;
    public MeterPay() throws java.security.NoSuchAlgorithmException {
        var generator = KeyGenerator.getInstance("HmacSHA256");
        generator.init(256);
        key = generator.generateKey();
    }

    @PostMapping("/reports/token")
    public Map<String,String> token(java.security.Principal user) {
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("meterpay").subject(user.getName())
            .issuedAt(now).expiresAt(now.plusSeconds(600)).claim("scope","report").build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        return Map.of("access_token",encoder.encode(JwtEncoderParameters.from(header,claims)).getTokenValue());
    }

    @Bean @Order(1)
    SecurityFilterChain reports(HttpSecurity http) throws Exception {
        var decoder = NimbusJwtDecoder.withSecretKey(key).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer("meterpay"));
        return http.securityMatcher("/api/report")
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a.requestMatchers(GET,"/api/report").hasAuthority("SCOPE_report")
                .anyRequest().denyAll())
            .oauth2ResourceServer(o -> o.jwt(j -> j.decoder(decoder))).build();
    }

    @Bean SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(a -> a
            .requestMatchers(GET,"/**").authenticated()
            .requestMatchers("/reports/token").authenticated()
            .anyRequest().hasRole("ADMIN"))
            .formLogin(f -> f.permitAll()).build();
    }
}
