package com.giuseppesica.maney.marketdata.dto;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Locale;

/** An ISIN (ISO 6166): country code, 9 alphanumerics, check digit. Case-insensitive; null is valid. */
@Documented
@Constraint(validatedBy = ValidIsin.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidIsin {

    String message() default "must be a valid ISIN such as IE00B4L5Y983";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<ValidIsin, String> {

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || isValidIsin(value.trim().toUpperCase(Locale.ROOT));
        }

        /**
         * Letters become two digits (A=10 ... Z=35), then the Luhn check runs on the whole digit string, check digit
         * included.
         */
        public static boolean isValidIsin(String isin) {
            if (!isin.matches("[A-Z]{2}[A-Z0-9]{9}[0-9]")) {
                return false;
            }
            StringBuilder digits = new StringBuilder();
            for (char c : isin.toCharArray()) {
                digits.append(Character.digit(c, 36));
            }
            int sum = 0;
            boolean doubled = false;
            for (int i = digits.length() - 1; i >= 0; i--) {
                int d = digits.charAt(i) - '0';
                if (doubled) {
                    d *= 2;
                    if (d > 9) {
                        d -= 9;
                    }
                }
                sum += d;
                doubled = !doubled;
            }
            return sum % 10 == 0;
        }
    }
}
