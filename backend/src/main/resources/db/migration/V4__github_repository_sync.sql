CREATE TABLE scm_connections (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    provider VARCHAR(24) NOT NULL DEFAULT 'GITHUB',
    account_login VARCHAR(190) NOT NULL,
    token_ciphertext TEXT NOT NULL,
    team_id BIGINT NOT NULL,
    created_by BIGINT NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    last_synced_at TIMESTAMP NULL,
    last_sync_status VARCHAR(24) NOT NULL DEFAULT 'NEVER',
    last_sync_error VARCHAR(500) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_scm_connection_team FOREIGN KEY (team_id) REFERENCES teams(id),
    CONSTRAINT fk_scm_connection_creator FOREIGN KEY (created_by) REFERENCES users(id),
    INDEX idx_scm_connection_team_active (team_id, active)
);

CREATE TABLE scm_repositories (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    connection_id BIGINT NOT NULL,
    provider_repo_id BIGINT NOT NULL,
    full_name VARCHAR(255) NOT NULL,
    owner_login VARCHAR(190) NOT NULL,
    repository_name VARCHAR(190) NOT NULL,
    html_url VARCHAR(1000) NOT NULL,
    default_branch VARCHAR(190) NOT NULL DEFAULT 'main',
    is_private BOOLEAN NOT NULL DEFAULT FALSE,
    selected BOOLEAN NOT NULL DEFAULT FALSE,
    last_synced_at TIMESTAMP NULL,
    last_sync_status VARCHAR(24) NOT NULL DEFAULT 'NEVER',
    last_sync_error VARCHAR(500) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_scm_repository_connection FOREIGN KEY (connection_id) REFERENCES scm_connections(id) ON DELETE CASCADE,
    CONSTRAINT uq_scm_repository_remote UNIQUE (connection_id, provider_repo_id),
    INDEX idx_scm_repository_selected (connection_id, selected)
);

ALTER TABLE pull_requests
    MODIFY COLUMN repository VARCHAR(255) NOT NULL,
    ADD COLUMN source_provider VARCHAR(24) NOT NULL DEFAULT 'MANUAL',
    ADD COLUMN source_repo_id BIGINT NULL,
    ADD COLUMN external_id VARCHAR(100) NULL,
    ADD COLUMN external_url VARCHAR(1000) NULL,
    ADD COLUMN external_author VARCHAR(190) NULL,
    ADD COLUMN external_state VARCHAR(24) NULL,
    ADD COLUMN external_created_at TIMESTAMP NULL,
    ADD COLUMN external_updated_at TIMESTAMP NULL,
    ADD COLUMN is_draft BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN changed_files INT NOT NULL DEFAULT 0,
    ADD COLUMN additions INT NOT NULL DEFAULT 0,
    ADD COLUMN deletions INT NOT NULL DEFAULT 0,
    ADD CONSTRAINT fk_pr_source_repository FOREIGN KEY (source_repo_id) REFERENCES scm_repositories(id) ON DELETE SET NULL,
    ADD CONSTRAINT uq_pr_external_identity UNIQUE (source_repo_id, external_id),
    ADD INDEX idx_pr_provider_status (source_provider, status),
    ADD INDEX idx_pr_external_updated (external_updated_at);

INSERT INTO permissions(permission_name, description) VALUES ('SCM_MANAGE', 'Connect and synchronize source-control repositories');
INSERT INTO role_permissions(role_name, permission_name) VALUES
    ('ADMIN', 'SCM_MANAGE'),
    ('TEAM_LEAD', 'SCM_MANAGE');
