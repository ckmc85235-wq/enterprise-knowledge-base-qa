ALTER TABLE kb_model_config
  ADD COLUMN chat_api_key_cipher      VARCHAR(512) DEFAULT NULL COMMENT 'AES-GCM 密文',
  ADD COLUMN embedding_api_key_cipher VARCHAR(512) DEFAULT NULL,
  ADD COLUMN rerank_api_key_cipher    VARCHAR(512) DEFAULT NULL;
