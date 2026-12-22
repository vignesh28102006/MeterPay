package dev.meterpay;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import static org.springframework.http.HttpMethod.GET;

@SpringBootApplication
public class MeterPay {
    public static void main(String[] args) {
        SpringApplication.run(MeterPay.class, args);
    }

    @Bean
    InMemoryUserDetailsManager accounts(@Value("${DEMO_PASSWORD}") String password) {
        if (password.length() < 12) throw new IllegalArgumentException("Use at least 12 characters");
        var hash = "{bcrypt}" + new BCryptPasswordEncoder().encode(password);
        return new InMemoryUserDetailsManager(
            User.withUsername("acme").password(hash).roles("ADMIN").build(),
            User.withUsername("viewer").password(hash).roles("VIEWER").build(),
            User.withUsername("orbit").password(hash).roles("ADMIN").build());
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(a -> a
            .requestMatchers(GET, "/**").authenticated()
            .anyRequest().hasRole("ADMIN"))
            .formLogin(f -> f.permitAll()).build();
    }
}
