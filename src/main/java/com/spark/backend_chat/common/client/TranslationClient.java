package com.spark.backend_chat.common.client;

public interface TranslationClient {

    String translate(String text, String targetLanguage);
}
