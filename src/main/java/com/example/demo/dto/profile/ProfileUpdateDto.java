package com.example.demo.dto.profile;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ProfileUpdateDto {

    @NotBlank
    @Email
    private String email;

    @NotBlank
    @Size(min = 3, max = 60)
    private String fullName;

    @Size(max = 40)
    private String phone;

    @Size(max = 300)
    private String bio;

    /** Required only when the email is changed. */
    @Size(max = 64)
    private String currentPassword;
}
