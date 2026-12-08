package com.campusgpt.backend.service;

public interface EmbeddingService {
    float[] embed(String text) throws Exception;
}
