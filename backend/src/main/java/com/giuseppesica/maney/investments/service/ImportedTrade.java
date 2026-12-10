package com.giuseppesica.maney.investments.service;

import com.giuseppesica.maney.investments.dto.TradeRequest;

/** A trade read from an import, with the key that recognizes it if the same file is imported again. */
public record ImportedTrade(TradeRequest request, String importKey) {}
