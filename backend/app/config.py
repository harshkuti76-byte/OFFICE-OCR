"""Application configuration loaded from environment variables and .env."""

from __future__ import annotations

from functools import lru_cache
from pathlib import Path

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict

PROJECT_ROOT = Path(__file__).resolve().parents[2]


class Settings(BaseSettings):
    """Runtime settings for Office-OCR Phase 1."""

    model_config = SettingsConfigDict(
        env_file=str(PROJECT_ROOT / ".env"),
        env_file_encoding="utf-8",
        extra="ignore",
    )

    app_name: str = Field(default="Office-OCR", alias="APP_NAME")
    app_host: str = Field(default="127.0.0.1", alias="APP_HOST")
    app_port: int = Field(default=8000, alias="APP_PORT")
    frontend_port: int = Field(default=5173, alias="FRONTEND_PORT")
    max_file_size_mb: int = Field(default=50, ge=1, le=500, alias="MAX_FILE_SIZE_MB")
    max_files_per_session: int = Field(default=50, ge=1, le=500, alias="MAX_FILES_PER_SESSION")
    storage_dir: str = Field(default="temporary_storage", alias="STORAGE_DIR")
    template_dir: str = Field(default="templates", alias="TEMPLATE_DIR")
    export_dir: str = Field(default="exports", alias="EXPORT_DIR")
    ocr_enabled: bool = Field(default=False, alias="OCR_ENABLED")
    local_ai_enabled: bool = Field(default=False, alias="LOCAL_AI_ENABLED")
    master_template_filename: str = Field(
        default="DATA- BLANK SHEET WITH FULL FORM.xlsx",
        alias="MASTER_TEMPLATE_FILENAME",
    )
    output_template_filename: str = Field(
        default="OCR_Code_and_Data.xlsx",
        alias="OUTPUT_TEMPLATE_FILENAME",
    )

    @property
    def max_file_size_bytes(self) -> int:
        return self.max_file_size_mb * 1024 * 1024

    def resolve_path(self, configured: str) -> Path:
        p = Path(configured)
        return p if p.is_absolute() else (PROJECT_ROOT / p).resolve()

    @property
    def storage_path(self) -> Path:
        return self.resolve_path(self.storage_dir)

    @property
    def template_path(self) -> Path:
        return self.resolve_path(self.template_dir)

    @property
    def export_path(self) -> Path:
        return self.resolve_path(self.export_dir)

    @property
    def database_path(self) -> Path:
        return self.storage_path / "office_ocr.db"

    @property
    def cors_origins(self) -> list[str]:
        return [
            f"http://127.0.0.1:{self.frontend_port}",
            f"http://localhost:{self.frontend_port}",
        ]


@lru_cache
def get_settings() -> Settings:
    """Return cached settings instance."""
    return Settings()

