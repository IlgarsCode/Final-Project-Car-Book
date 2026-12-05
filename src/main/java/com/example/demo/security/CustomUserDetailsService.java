package com.example.demo.security;

import com.example.demo.model.User;              // ✅ BU vacibdir
import com.example.demo.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.*;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;
    private final LoginAttemptService loginAttemptService;

    @Override
    public UserDetails loadUserByUsername(String email) {


        User user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new UsernameNotFoundException("User tapılmadı"));

        if (Boolean.FALSE.equals(user.getIsActive())) {
            throw new DisabledException("User deaktivdir");
        }

        var authorities = user.getRoles()
                .stream()
                .map(r -> new SimpleGrantedAuthority(r.getName().name()))
                .toList();

        return org.springframework.security.core.userdetails.User
                .withUsername(user.getEmail())
                .password(user.getPasswordHash())
                .authorities(authorities)
                // Brute-force protection: a locked account is refused by DaoAuthenticationProvider *before*
                // the password is checked (LockedException -> /giris?kilid=1), so guessing cannot continue.
                .accountLocked(loginAttemptService.isBlocked(email, ClientIp.current()))
                .build();
    }
}
