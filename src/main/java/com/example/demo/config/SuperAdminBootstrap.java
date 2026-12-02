package com.example.demo.config;

import com.example.demo.model.Role;
import com.example.demo.model.User;
import com.example.demo.model.enums.RoleName;
import com.example.demo.repository.RoleRepository;
import com.example.demo.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Grants ROLE_ADMIN + ROLE_SUPER_ADMIN to the account given in app.bootstrap.super-admin-email
 * (env APP_BOOTSTRAP_SUPER_ADMIN_EMAIL) on startup. The account must already exist (register it first).
 * Idempotent; does nothing when the property is empty.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SuperAdminBootstrap implements ApplicationRunner {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;

    @Value("${app.bootstrap.super-admin-email:}")
    private String superAdminEmail;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (superAdminEmail == null || superAdminEmail.isBlank()) return;

        User user = userRepository.findByEmailIgnoreCase(superAdminEmail.trim()).orElse(null);
        if (user == null) {
            log.warn("app.bootstrap.super-admin-email is set, but no user {} exists yet. Register it, then restart.",
                    superAdminEmail);
            return;
        }
        boolean changed = false;
        for (RoleName name : new RoleName[]{RoleName.ROLE_USER, RoleName.ROLE_ADMIN, RoleName.ROLE_SUPER_ADMIN}) {
            Role role = roleRepository.findByName(name).orElse(null);
            if (role == null) {
                log.warn("Role {} is missing (database migrations not applied?)", name);
                continue;
            }
            if (user.getRoles().stream().noneMatch(r -> r.getName() == name)) {
                user.getRoles().add(role);
                changed = true;
            }
        }
        if (changed) {
            userRepository.save(user);
            log.info("Granted ROLE_ADMIN and ROLE_SUPER_ADMIN to {}", user.getEmail());
        }
    }
}
