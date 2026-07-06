CREATE TABLE metric_definitions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(120) NOT NULL,
    version integer NOT NULL,
    name_th varchar(255) NOT NULL,
    name_en varchar(255) NOT NULL,
    description text NOT NULL,
    unit_type varchar(20) NOT NULL,
    aggregation_type varchar(30) NOT NULL,
    calculation_expression text NOT NULL,
    source_owner varchar(120) NOT NULL,
    effective_from date NOT NULL,
    effective_to date,
    status varchar(20) NOT NULL DEFAULT 'DRAFT',
    created_at timestamptz NOT NULL DEFAULT now(),
    approved_by uuid REFERENCES users(id),
    approved_at timestamptz,
    CONSTRAINT uq_metric_definition UNIQUE(code, version),
    CONSTRAINT ck_metric_effective_range
        CHECK(effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT ck_metric_unit
        CHECK(unit_type IN ('MONEY','COUNT','QUANTITY','PERCENT','DAYS','SCORE')),
    CONSTRAINT ck_metric_status
        CHECK(status IN ('DRAFT','APPROVED','RETIRED'))
);

CREATE TABLE metric_snapshots (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_scope_hash char(64) NOT NULL,
    period_start date NOT NULL,
    period_end date NOT NULL,
    accounting_basis varchar(20) NOT NULL DEFAULT 'ACCRUAL',
    currency char(3) NOT NULL DEFAULT 'THB',
    source_cutoff_at timestamptz NOT NULL,
    reconciliation_status varchar(30) NOT NULL,
    source_watermark_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    content_hash char(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_metric_snapshot_hash UNIQUE(company_id, content_hash),
    CONSTRAINT ck_metric_snapshot_period CHECK(period_end >= period_start)
);
CREATE INDEX ix_metric_snapshots_period
    ON metric_snapshots(company_id, period_end DESC, source_cutoff_at DESC);

CREATE TABLE metric_values (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    metric_snapshot_id uuid NOT NULL REFERENCES metric_snapshots(id) ON DELETE CASCADE,
    metric_definition_id uuid NOT NULL REFERENCES metric_definitions(id),
    dimensions_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    dimensions_hash char(64) NOT NULL,
    numeric_value numeric(24,6) NOT NULL,
    source_count bigint NOT NULL DEFAULT 0,
    drill_through_query_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT uq_metric_value UNIQUE
        (metric_snapshot_id, metric_definition_id, dimensions_hash),
    CONSTRAINT ck_metric_source_count CHECK(source_count >= 0)
);
CREATE INDEX ix_metric_values_lookup
    ON metric_values(company_id, metric_definition_id, metric_snapshot_id);
CREATE INDEX ix_metric_values_dimensions ON metric_values USING gin(dimensions_json);

CREATE TABLE timeline_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid REFERENCES branches(id),
    occurred_at timestamptz NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT now(),
    event_type varchar(120) NOT NULL,
    category varchar(40) NOT NULL,
    aggregate_type varchar(80) NOT NULL,
    aggregate_id uuid NOT NULL,
    actor_user_id uuid REFERENCES users(id),
    title_th varchar(500) NOT NULL,
    summary_th varchar(2000),
    amount numeric(19,4),
    currency char(3),
    correlation_id uuid NOT NULL,
    source_event_id uuid NOT NULL,
    visibility varchar(20) NOT NULL DEFAULT 'COMPANY',
    metadata_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    previous_hash char(64),
    event_hash char(64) NOT NULL,
    CONSTRAINT uq_timeline_source UNIQUE(company_id, source_event_id),
    CONSTRAINT ck_timeline_money CHECK
        ((amount IS NULL AND currency IS NULL) OR (amount IS NOT NULL AND currency IS NOT NULL))
);
CREATE INDEX ix_timeline_company_time
    ON timeline_events(company_id, occurred_at DESC, id);
CREATE INDEX ix_timeline_aggregate
    ON timeline_events(company_id, aggregate_type, aggregate_id, occurred_at);

CREATE TABLE scorecard_definitions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(80) NOT NULL,
    version integer NOT NULL,
    name_th varchar(255) NOT NULL,
    effective_from date NOT NULL,
    effective_to date,
    status varchar(20) NOT NULL DEFAULT 'DRAFT',
    minimum_completeness numeric(5,4) NOT NULL DEFAULT 0.7000,
    band_config_json jsonb NOT NULL,
    methodology_json jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    approved_by uuid REFERENCES users(id),
    approved_at timestamptz,
    CONSTRAINT uq_scorecard_definition UNIQUE(code, version),
    CONSTRAINT ck_scorecard_completeness
        CHECK(minimum_completeness BETWEEN 0 AND 1)
);

CREATE TABLE scorecard_pillars (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    scorecard_definition_id uuid NOT NULL
        REFERENCES scorecard_definitions(id) ON DELETE CASCADE,
    code varchar(80) NOT NULL,
    name_th varchar(255) NOT NULL,
    weight numeric(7,4) NOT NULL,
    sequence integer NOT NULL,
    calculation_config_json jsonb NOT NULL,
    CONSTRAINT uq_scorecard_pillar UNIQUE(scorecard_definition_id, code),
    CONSTRAINT uq_scorecard_pillar_sequence UNIQUE(scorecard_definition_id, sequence),
    CONSTRAINT ck_scorecard_pillar_weight CHECK(weight > 0 AND weight <= 100)
);

CREATE TABLE health_score_snapshots (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_scope_hash char(64) NOT NULL,
    scorecard_definition_id uuid NOT NULL REFERENCES scorecard_definitions(id),
    metric_snapshot_id uuid NOT NULL REFERENCES metric_snapshots(id),
    as_of_date date NOT NULL,
    total_score numeric(6,2),
    band varchar(20) NOT NULL,
    completeness numeric(5,4) NOT NULL,
    status varchar(30) NOT NULL,
    top_drivers_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    recommended_actions_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    calculation_hash char(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_health_score_calculation UNIQUE(company_id, calculation_hash),
    CONSTRAINT ck_health_total_score
        CHECK(total_score IS NULL OR total_score BETWEEN 0 AND 100),
    CONSTRAINT ck_health_completeness CHECK(completeness BETWEEN 0 AND 1),
    CONSTRAINT ck_health_band
        CHECK(band IN ('EXCELLENT','GOOD','WARNING','CRITICAL','INSUFFICIENT_DATA'))
);
CREATE INDEX ix_health_score_company_date
    ON health_score_snapshots(company_id, as_of_date DESC);

CREATE TABLE health_score_pillar_results (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    health_score_snapshot_id uuid NOT NULL
        REFERENCES health_score_snapshots(id) ON DELETE CASCADE,
    scorecard_pillar_id uuid NOT NULL REFERENCES scorecard_pillars(id),
    raw_score numeric(6,2),
    weighted_score numeric(6,2),
    completeness numeric(5,4) NOT NULL,
    drivers_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    CONSTRAINT uq_health_pillar_result UNIQUE
        (health_score_snapshot_id, scorecard_pillar_id),
    CONSTRAINT ck_health_pillar_scores CHECK(
        (raw_score IS NULL OR raw_score BETWEEN 0 AND 100)
        AND (weighted_score IS NULL OR weighted_score BETWEEN 0 AND 100)
        AND completeness BETWEEN 0 AND 1)
);

CREATE TABLE ai_conversations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    user_id uuid NOT NULL REFERENCES users(id),
    branch_scope_json jsonb NOT NULL,
    purpose varchar(40) NOT NULL DEFAULT 'BUSINESS_ASSISTANT',
    title varchar(500),
    status varchar(20) NOT NULL DEFAULT 'ACTIVE',
    retention_until date NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_ai_conversations_user
    ON ai_conversations(company_id, user_id, updated_at DESC);

CREATE TABLE ai_messages (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    conversation_id uuid NOT NULL REFERENCES ai_conversations(id) ON DELETE CASCADE,
    sequence integer NOT NULL,
    role varchar(20) NOT NULL,
    content_ciphertext bytea,
    content_hash char(64) NOT NULL,
    answer_type varchar(30),
    model_provider varchar(80),
    model_name varchar(120),
    model_version varchar(120),
    prompt_template_version varchar(80),
    metric_snapshot_id uuid REFERENCES metric_snapshots(id),
    token_usage_json jsonb,
    safety_result_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_ai_message_sequence UNIQUE(conversation_id, sequence),
    CONSTRAINT ck_ai_message_role CHECK(role IN ('USER','ASSISTANT','SYSTEM'))
);

CREATE TABLE ai_tool_runs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    ai_message_id uuid NOT NULL REFERENCES ai_messages(id) ON DELETE CASCADE,
    sequence integer NOT NULL,
    tool_code varchar(120) NOT NULL,
    tool_version varchar(40) NOT NULL,
    permission_code varchar(120) NOT NULL,
    arguments_json jsonb NOT NULL,
    result_hash char(64),
    result_summary_json jsonb,
    status varchar(20) NOT NULL,
    duration_ms integer,
    error_code varchar(120),
    started_at timestamptz NOT NULL,
    completed_at timestamptz,
    CONSTRAINT uq_ai_tool_sequence UNIQUE(ai_message_id, sequence),
    CONSTRAINT ck_ai_tool_duration CHECK(duration_ms IS NULL OR duration_ms >= 0)
);
CREATE INDEX ix_ai_tool_runs_audit ON ai_tool_runs(company_id, tool_code, started_at DESC);

CREATE TABLE ml_models (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    model_key varchar(120) NOT NULL,
    version varchar(80) NOT NULL,
    model_type varchar(40) NOT NULL,
    target_code varchar(120) NOT NULL,
    artifact_uri varchar(1000) NOT NULL,
    artifact_hash char(64) NOT NULL,
    feature_schema_json jsonb NOT NULL,
    training_config_json jsonb NOT NULL,
    evaluation_json jsonb NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'CANDIDATE',
    trained_at timestamptz NOT NULL,
    promoted_by uuid REFERENCES users(id),
    promoted_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_ml_model_version UNIQUE(model_key, version),
    CONSTRAINT ck_ml_model_status
        CHECK(status IN ('CANDIDATE','SHADOW','PRODUCTION','RETIRED','REJECTED'))
);

CREATE TABLE forecast_runs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    ml_model_id uuid NOT NULL REFERENCES ml_models(id),
    target_code varchar(120) NOT NULL,
    dimensions_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    training_cutoff date NOT NULL,
    horizon_start date NOT NULL,
    horizon_end date NOT NULL,
    source_snapshot_hash char(64) NOT NULL,
    backtest_metrics_json jsonb NOT NULL,
    drift_status varchar(20) NOT NULL DEFAULT 'UNKNOWN',
    status varchar(20) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_forecast_horizon CHECK(horizon_end >= horizon_start)
);
CREATE INDEX ix_forecast_runs_lookup
    ON forecast_runs(company_id, target_code, created_at DESC);

CREATE TABLE forecast_values (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    forecast_run_id uuid NOT NULL REFERENCES forecast_runs(id) ON DELETE CASCADE,
    forecast_date date NOT NULL,
    point_value numeric(24,6) NOT NULL,
    lower_value numeric(24,6) NOT NULL,
    upper_value numeric(24,6) NOT NULL,
    actual_value numeric(24,6),
    CONSTRAINT uq_forecast_value UNIQUE(forecast_run_id, forecast_date),
    CONSTRAINT ck_forecast_interval
        CHECK(lower_value <= point_value AND point_value <= upper_value)
);

CREATE TABLE anomaly_rules (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(120) NOT NULL,
    version integer NOT NULL,
    category varchar(40) NOT NULL,
    severity varchar(20) NOT NULL,
    effective_from date NOT NULL,
    effective_to date,
    rule_config_json jsonb NOT NULL,
    explanation_template_th text NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'DRAFT',
    created_at timestamptz NOT NULL DEFAULT now(),
    approved_by uuid REFERENCES users(id),
    approved_at timestamptz,
    CONSTRAINT uq_anomaly_rule UNIQUE(code, version)
);

CREATE TABLE risk_cases (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid REFERENCES branches(id),
    case_number varchar(50) NOT NULL,
    category varchar(40) NOT NULL,
    severity varchar(20) NOT NULL,
    risk_score numeric(6,3) NOT NULL,
    status varchar(30) NOT NULL DEFAULT 'OPEN',
    subject_type varchar(80) NOT NULL,
    subject_id uuid NOT NULL,
    assigned_to uuid REFERENCES users(id),
    due_at timestamptz,
    disposition varchar(40),
    disposition_reason text,
    resolved_by uuid REFERENCES users(id),
    resolved_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_risk_case_number UNIQUE(company_id, case_number),
    CONSTRAINT ck_risk_score CHECK(risk_score BETWEEN 0 AND 100)
);
CREATE INDEX ix_risk_cases_queue
    ON risk_cases(company_id, status, severity, created_at DESC);

CREATE TABLE risk_signals (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    risk_case_id uuid NOT NULL REFERENCES risk_cases(id) ON DELETE CASCADE,
    anomaly_rule_id uuid REFERENCES anomaly_rules(id),
    ml_model_id uuid REFERENCES ml_models(id),
    signal_code varchar(120) NOT NULL,
    score numeric(6,3) NOT NULL,
    explanation_th text NOT NULL,
    evidence_json jsonb NOT NULL,
    detected_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_risk_signal_score CHECK(score BETWEEN 0 AND 100)
);

CREATE TABLE ocr_jobs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    document_version_id uuid NOT NULL REFERENCES document_versions(id),
    provider_code varchar(80) NOT NULL,
    provider_model_version varchar(120) NOT NULL,
    status varchar(30) NOT NULL DEFAULT 'PENDING',
    classification varchar(80),
    classification_confidence numeric(6,5),
    duplicate_cluster_id uuid,
    extraction_json jsonb,
    review_status varchar(30) NOT NULL DEFAULT 'NOT_READY',
    reviewed_by uuid REFERENCES users(id),
    reviewed_at timestamptz,
    correction_json jsonb,
    error_code varchar(120),
    attempts integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    completed_at timestamptz,
    CONSTRAINT ck_ocr_confidence CHECK(
        classification_confidence IS NULL
        OR classification_confidence BETWEEN 0 AND 1)
);
CREATE INDEX ix_ocr_review_queue
    ON ocr_jobs(company_id, review_status, created_at)
    WHERE review_status IN ('NOT_READY','NEEDS_REVIEW');

CREATE TABLE ocr_field_extractions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    ocr_job_id uuid NOT NULL REFERENCES ocr_jobs(id) ON DELETE CASCADE,
    field_code varchar(120) NOT NULL,
    page_number integer NOT NULL,
    raw_value text,
    normalized_value text,
    confidence numeric(6,5) NOT NULL,
    bounding_polygon_json jsonb,
    validation_status varchar(30) NOT NULL DEFAULT 'UNVALIDATED',
    reviewer_value text,
    CONSTRAINT ck_ocr_field_page CHECK(page_number > 0),
    CONSTRAINT ck_ocr_field_confidence CHECK(confidence BETWEEN 0 AND 1)
);
CREATE INDEX ix_ocr_fields_job ON ocr_field_extractions(ocr_job_id, field_code);

CREATE TABLE tax_obligation_rules (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(100) NOT NULL,
    version integer NOT NULL,
    form_type varchar(30) NOT NULL,
    effective_from date NOT NULL,
    effective_to date,
    applicability_json jsonb NOT NULL,
    due_date_rule_json jsonb NOT NULL,
    legal_reference_url varchar(1000) NOT NULL,
    source_published_at date,
    status varchar(30) NOT NULL DEFAULT 'DRAFT',
    approved_by uuid REFERENCES users(id),
    approved_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_tax_obligation_rule UNIQUE(code, version),
    CONSTRAINT ck_tax_obligation_interval
        CHECK(effective_to IS NULL OR effective_to >= effective_from)
);

CREATE TABLE tax_obligations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid REFERENCES branches(id),
    tax_obligation_rule_id uuid NOT NULL REFERENCES tax_obligation_rules(id),
    form_type varchar(30) NOT NULL,
    period_start date NOT NULL,
    period_end date NOT NULL,
    due_date date NOT NULL,
    status varchar(30) NOT NULL DEFAULT 'UPCOMING',
    filing_workspace_type varchar(30),
    filing_workspace_id uuid,
    readiness_score numeric(6,3),
    exceptions_count integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_tax_obligation UNIQUE NULLS NOT DISTINCT
        (company_id, branch_id, form_type, period_start, period_end),
    CONSTRAINT ck_tax_obligation_period CHECK(period_end >= period_start),
    CONSTRAINT ck_tax_readiness
        CHECK(readiness_score IS NULL OR readiness_score BETWEEN 0 AND 100)
);
CREATE INDEX ix_tax_obligations_due
    ON tax_obligations(company_id, status, due_date);

INSERT INTO permissions(code, description) VALUES
('assistant:use', 'Use permission-scoped business assistant tools'),
('assistant:accounting', 'Ask accounting and profitability questions'),
('assistant:tax', 'Ask tax preparation questions'),
('assistant:inventory', 'Ask inventory planning questions'),
('forecast:read', 'View forecasts and model quality'),
('forecast:manage', 'Run, promote and retire forecast models'),
('risk:read', 'View anomaly risk cases'),
('risk:investigate', 'Investigate and resolve anomaly risk cases'),
('health-score:read', 'View Business Health Score and drivers');

INSERT INTO scorecard_definitions(
    code, version, name_th, effective_from, status, minimum_completeness,
    band_config_json, methodology_json
) VALUES (
    'BUSINESS_HEALTH_DEFAULT', 1, 'คะแนนสุขภาพธุรกิจมาตรฐาน',
    DATE '2026-01-01', 'DRAFT', 0.7000,
    '{"excellent":{"min":85},"good":{"min":70},"warning":{"min":50},"critical":{"min":0}}',
    '{"notice":"Not a credit score. Requires governance approval before production use."}'
);

INSERT INTO scorecard_pillars(
    scorecard_definition_id, code, name_th, weight, sequence, calculation_config_json
)
SELECT id, pillar.code, pillar.name_th, pillar.weight, pillar.sequence, '{}'::jsonb
FROM scorecard_definitions
CROSS JOIN (VALUES
    ('PROFITABILITY', 'ความสามารถในการทำกำไร', 20.0000, 1),
    ('LIQUIDITY', 'สภาพคล่อง', 20.0000, 2),
    ('TAX_READINESS', 'ความพร้อมด้านภาษี', 15.0000, 3),
    ('RECEIVABLES', 'ลูกหนี้', 15.0000, 4),
    ('PAYABLES', 'เจ้าหนี้', 10.0000, 5),
    ('INVENTORY', 'สินค้าคงคลัง', 20.0000, 6)
) AS pillar(code, name_th, weight, sequence)
WHERE scorecard_definitions.code = 'BUSINESS_HEALTH_DEFAULT'
  AND scorecard_definitions.version = 1;

