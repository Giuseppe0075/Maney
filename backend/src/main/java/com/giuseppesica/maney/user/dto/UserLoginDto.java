package com.giuseppesica.maney.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Data Transfer Object for user login requests.
 * Contains email and password required for authentication.
 */
@NoArgsConstructor
@Getter
@Setter
public class UserLoginDto {

    /**
     * User's email address for authentication.
     */
    @NotBlank
    @Email
    @Size(max = 255)
    private String email;

    /**
     * User's password for authentication.
     */
    @NotBlank
    @Size(max = 128)
    private String password;
}

