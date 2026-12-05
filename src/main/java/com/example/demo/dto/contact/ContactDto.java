package com.example.demo.dto.contact;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ContactDto {
    @NotBlank(message = "Adınızı yazın")
    @Size(max = 100)
    private String name;

    @NotBlank(message = "E-poçt ünvanını yazın")
    @Email(message = "E-poçt ünvanı düzgün deyil")
    @Size(max = 190)
    private String email;

    @Size(max = 150)
    private String subject;

    @NotBlank(message = "Mesaj boş ola bilməz")
    @Size(max = 5000, message = "Mesaj çox uzundur")
    private String message;

    private String address;
    private String phone;

}