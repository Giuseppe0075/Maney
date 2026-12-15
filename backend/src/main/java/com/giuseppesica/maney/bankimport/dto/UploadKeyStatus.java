package com.giuseppesica.maney.bankimport.dto;

import java.time.Instant;

/** Whether the user has an upload key, and when it was last used (null if never). */
public record UploadKeyStatus(boolean active, Instant createdAt, Instant lastUsedAt) {}
