package com.example.demo.dto.profile;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class PasswordChangeDto {

    @NotBlank
    private String oldPassword;

    @NotBlank
    @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).{8,64}$",
             message = "Şifrə ən azı 8 simvol olmalı, hərf və rəqəm içərməlidir")
    private String newPassword;

    @NotBlank
    @Size(min = 6, max = 64)
    private String confirmNewPassword;
}
