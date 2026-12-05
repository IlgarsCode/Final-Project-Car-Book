package com.example.demo.services.impl;

import com.example.demo.dto.profile.ProfileUpdateDto;
import com.example.demo.model.User;
import com.example.demo.repository.UserRepository;
import com.example.demo.services.EmailService;
import com.example.demo.services.storage.FileStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProfileServiceImplTest {

    @Mock UserRepository userRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock FileStorageService fileStorageService;
    @Mock EmailService emailService;
    @InjectMocks ProfileServiceImpl service;

    private User user;

    @BeforeEach
    void setUp() {
        user = new User();
        user.setId(1L);
        user.setEmail("old@example.test");
        user.setPasswordHash("HASH");
        when(userRepository.findByEmailIgnoreCase("old@example.test")).thenReturn(Optional.of(user));
    }

    private ProfileUpdateDto form(String email, String currentPassword) {
        ProfileUpdateDto dto = new ProfileUpdateDto();
        dto.setEmail(email);
        dto.setFullName("Name Surname");
        dto.setCurrentPassword(currentPassword);
        return dto;
    }

    @Test
    void emailChangeWithoutCorrectPasswordIsRejected() {
        when(passwordEncoder.matches("wrong", "HASH")).thenReturn(false);

        assertThatThrownBy(() -> service.updateProfile("old@example.test", form("new@example.test", "wrong")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.updateProfile("old@example.test", form("new@example.test", null)))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(user.getEmail()).isEqualTo("old@example.test");
        verify(userRepository, never()).save(any());
        verifyNoInteractions(emailService);
    }

    @Test
    void emailChangeWithCorrectPasswordNotifiesTheOldAddress() {
        when(passwordEncoder.matches("right", "HASH")).thenReturn(true);

        service.updateProfile("old@example.test", form("New@Example.test", "right"));

        assertThat(user.getEmail()).isEqualTo("new@example.test");
        verify(emailService).sendEmailChangedNotice("old@example.test", "new@example.test");
    }

    @Test
    void otherProfileChangesNeedNoPassword() {
        service.updateProfile("old@example.test", form("old@example.test", null));

        verify(userRepository).save(user);
        verifyNoInteractions(passwordEncoder, emailService);
    }
}
