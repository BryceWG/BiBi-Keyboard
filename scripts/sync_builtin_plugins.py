# /// script
# requires-python = ">=3.10"
# ///
"""Validate the local BiBi-Keyboard-Plugins dist and sync built-in ASR plugin assets.

The independent plugin repository produces an unsigned local build index plus one
single-file script and one extracted manifest per plugin. This script verifies that
index's paths, manifest contract, and SHA-256 digests, stages the complete desired
`assets/plugins/` state into a temporary directory, re-validates the staged
`manifest-lock.json`, and only then updates the Gradle asset directory. APK scripts
use stable `scripts/<id>.bibi-asr.js` paths and bundled icons use `icons/<file>.webp`
paths. Each file is replaced atomically, with the lock written last. Afterward,
cleanup removes only obsolete script/icon files referenced by the previous lock,
including scripts with version or digest suffixes. Cleanup stays within real
`scripts/` and `icons/` directories and leaves unrelated assets untouched.

Official online distribution and signature verification are out of scope for this
local trusted build path.
"""

import argparse
import hashlib
import json
import math
import os
import re
import stat
import sys
import tempfile
from dataclasses import dataclass, field
from pathlib import Path, PurePosixPath
from typing import Any
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_DIST = ROOT / "BiBi-Keyboard-Plugins" / "dist"
DEFAULT_TARGET = ROOT / "app" / "src" / "main" / "assets" / "plugins"

LOCAL_INDEX_FILENAME = "local-index.json"
LOCAL_INDEX_KIND = "bibi-keyboard-plugins-local-build"
LOCK_FILENAME = "manifest-lock.json"
LOCK_SCHEMA_VERSION = 1
PLUGIN_API_VERSION = 1
PLUGIN_SOURCE_MAX_BYTES = 2 * 1024 * 1024
PLUGIN_ICON_URL_MAX_LENGTH = 2048
PLUGIN_RELEASE_NOTES_MAX_CHARS = 1000

PLUGIN_ID_RE = re.compile(r"^[a-z0-9][a-z0-9._-]{1,63}$")
SEMVER_RE = re.compile(
    r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)"
    r"(?:-(?:0|[1-9]\d*|\d*[A-Za-z-][0-9A-Za-z-]*)"
    r"(?:\.(?:0|[1-9]\d*|\d*[A-Za-z-][0-9A-Za-z-]*))*)?"
    r"(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?$"
)
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
DOMAIN_CHARS_RE = re.compile(r"^[a-z0-9.-]+$")
DOMAIN_LABEL_RE = re.compile(r"^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")
HEADER_NAME_RE = re.compile(r"^[a-z0-9!#$%&'*+\-.^_`|~]+$")
SAFE_ASSET_SEGMENT_RE = re.compile(r"^[A-Za-z0-9._+-]+$")
CLASS_NAME_RE = re.compile(r"^[A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)+$")
VARIANT_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]*$")

NATIVE_RESERVED_IDS = {
    "siliconflow_free",
}

# Aliases mirrored from the host AsrVendorRegistry / LegacyVendorIdMapper.
LEGACY_ALIAS_OWNERS = {
    "volc": "volc",
    "siliconflow": "siliconflow",
    "elevenlabs": "elevenlabs",
    "openai": "openai",
    "openrouter": "openrouter",
    "open_router": "openrouter",
    "dashscope": "dashscope",
    "gemini": "gemini",
    "soniox": "soniox",
    "stepaudio": "stepaudio",
    "step_audio": "stepaudio",
    "stepfun": "stepaudio",
    "zhipu": "zhipu",
    "cohere": "cohere",
    "tencent": "tencent",
    "deepseek": "deepseek",
    "mimo": "mimo",
    "mimo_asr": "mimo",
    "sensevoice": "sensevoice",
    "funasr_nano": "funasr_nano",
    "funasr": "funasr_nano",
    "qwen3_asr": "qwen3_asr",
    "qwen_asr": "qwen3_asr",
    "qwen3asr": "qwen3_asr",
    "parakeet": "parakeet",
    "nemo_parakeet": "parakeet",
    "giga_am": "giga_am",
    "gigaam": "giga_am",
    "firered_asr": "firered_asr",
    "telespeech": "firered_asr",
    "x_asr": "x_asr",
    "x-asr": "x_asr",
    "paraformer": "x_asr",
    "siliconflow_free": "siliconflow_free",
}

DISPLAY_TAGS = {
    "online",
    "local",
    "recommended",
    "streaming",
    "non_streaming",
    "pseudo_streaming",
    "custom",
    "chinese_dialect",
    "russian",
    "accurate",
}
CAPABILITIES = {
    "batch",
    "streaming",
    "pseudo_streaming",
    "local",
    "backup_candidate",
    "hotwords",
    "precompiled_hotwords",
    "context_prompt",
    "language_hint",
    "voice_edit_native",
    "multi_profile",
}
PLUGIN_RUNTIMES = {"js", "local_sherpa"}
SHERPA_ENGINES = {"offline_sherpa", "x_asr_streaming"}
SHERPA_FIELD_TARGETS = {"family", "model", "recognizer"}
SHERPA_SOURCE_KINDS = {"file", "dir", "config", "const", "hotwords"}
SHERPA_CASTS = {"string", "int", "float", "boolean"}
SHERPA_RUNTIME_CONFIG_KEYS = {
    "numThreads",
    "keepAliveMinutes",
    "preloadEnabled",
    "pseudoStream",
}
AUDIO_FORMATS = {
    "pcm_16k_mono",
    "pcm_24k_mono",
    "wav_16k_mono",
    "ogg_opus_16k",
    "mp3_16k",
    "aac_adts_16k",
    "m4a_aac_16k",
}
FIELD_TYPES = {
    "text",
    "secret",
    "secret_list",
    "select",
    "multi_select",
    "switch",
    "int",
    "slider",
    "action_link",
}
FIELD_ROLES = {
    "credential",
    "endpoint",
    "model",
    "language",
    "prompt",
    "streaming_toggle",
    "runtime_option",
}
RECORDED_AUDIO_REPLAY_MODES = {
    "direct_file",
    "replay_stream",
    "mapped_fallback",
    "unsupported",
}
RECORDED_AUDIO_REPLAY_DEFAULT_MODES = {
    "direct_file",
    "replay_stream",
    "unsupported",
}


class SyncError(Exception):
    pass


@dataclass(frozen=True)
class DistPlugin:
    plugin_id: str
    version: str
    manifest: dict[str, Any]
    script_rel: str
    script_bytes: bytes
    script_sha256: str
    bundled_icon: dict[str, str] | None = None
    bundled_icon_bytes: dict[str, bytes] = field(default_factory=dict)


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _reject_constant(value: str) -> None:
    raise ValueError(f"non-finite JSON number {value}")


def _no_duplicate_object_pairs(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"duplicate JSON key {key!r}")
        result[key] = value
    return result


def parse_json_strict(raw: bytes, label: str) -> Any:
    try:
        text = raw.decode("utf-8")
    except UnicodeDecodeError as error:
        raise SyncError(f"{label}: must be valid UTF-8 ({error})") from error
    try:
        return json.loads(
            text,
            object_pairs_hook=_no_duplicate_object_pairs,
            parse_constant=_reject_constant,
        )
    except (json.JSONDecodeError, ValueError) as error:
        raise SyncError(f"{label}: invalid JSON ({error})") from error


def dump_json(value: Any) -> bytes:
    return (json.dumps(value, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def _fail(path: str, message: str) -> None:
    raise SyncError(f"{path}: {message}")


def _required(obj: dict[str, Any], key: str, path: str) -> Any:
    if key not in obj:
        _fail(path, "is required")
    return obj[key]


def _is_plain_dict(value: Any) -> bool:
    return type(value) is dict


def _expect_array(value: Any, path: str) -> list[Any]:
    if type(value) is not list:
        _fail(path, "must be a JSON array")
    return value


def _expect_string(value: Any, path: str, allow_blank: bool = False) -> str:
    if type(value) is not str:
        _fail(path, "must be a string")
    if not allow_blank and value.strip() == "":
        _fail(path, "must not be blank")
    return value


def _expect_bool(value: Any, path: str) -> bool:
    if type(value) is not bool:
        _fail(path, "must be a boolean")
    return value


def _expect_int(value: Any, path: str) -> int:
    if type(value) is bool or type(value) not in (int, float):
        _fail(path, "must be an integer")
    if isinstance(value, float):
        if not (value == value and abs(value) != float("inf")):
            _fail(path, "must be an integer")
        if value.is_integer() is False:
            _fail(path, "must be an integer")
    number = int(value)
    if number < -(2**31) or number > 2**31 - 1:
        _fail(path, "must be a 32-bit integer")
    return number


def validate_plugin_id(value: Any, path: str) -> str:
    plugin_id = _expect_string(value, path)
    if PLUGIN_ID_RE.fullmatch(plugin_id) is None:
        _fail(path, "must match the provider id format")
    return plugin_id


def _validate_icon_url(value: Any, path: str) -> str:
    message = "must be a valid HTTPS icon URL without credentials or fragment"
    if type(value) is not str:
        _fail(path, "must be a string")
    if len(value) > PLUGIN_ICON_URL_MAX_LENGTH:
        _fail(path, f"{message} (maximum {PLUGIN_ICON_URL_MAX_LENGTH} characters)")
    if value == "" or value.strip() != value or any(ch.isspace() for ch in value):
        _fail(path, message)
    try:
        parsed = urlsplit(value)
        host = parsed.hostname
    except ValueError:
        _fail(path, message)
    if parsed.scheme.lower() != "https" or not host:
        _fail(path, message)
    if parsed.username not in (None, "") or parsed.password not in (None, ""):
        _fail(path, message)
    if parsed.fragment or "#" in value:
        _fail(path, message)
    return value


def _validate_icon(value: Any, path: str) -> None:
    if type(value) is str:
        _validate_icon_url(value, path)
        return
    if not _is_plain_dict(value):
        _fail(path, "must be a string or an object with light/dark URLs")
    for key in value:
        if key not in ("light", "dark"):
            _fail(f"{path}.{key}", "is not a supported icon field")
    _validate_icon_url(_required(value, "light", f"{path}.light"), f"{path}.light")
    if "dark" in value:
        _validate_icon_url(value["dark"], f"{path}.dark")


def _validate_localized(value: Any, path: str, require_visible: bool) -> None:
    if type(value) is str:
        if require_visible and value.strip() == "":
            _fail(path, "must not be blank")
        return
    if not _is_plain_dict(value):
        _fail(path, "must be a string or localized text object")
    default_value = _required(value, "default", f"{path}.default")
    if type(default_value) is not str:
        _fail(f"{path}.default", "must be a string")
    if require_visible and default_value.strip() == "":
        _fail(f"{path}.default", "must not be blank")
    for key, item in value.items():
        if key == "default":
            continue
        if type(key) is not str or key.strip() == "":
            _fail(path, "localized text language key must not be blank")
        if type(item) is not str:
            _fail(f"{path}.translations", "must be a string")


def _validate_localized_release_notes(value: Any, path: str) -> None:
    _validate_localized(value, path, True)
    entries = [(path, value)] if type(value) is str else list(value.items())
    for key, item in entries:
        item_path = path if key == path else f"{path}.{key}"
        trimmed = item.strip()
        if trimmed == "":
            _fail(item_path, "must not be blank")
        if len(trimmed) > PLUGIN_RELEASE_NOTES_MAX_CHARS:
            _fail(item_path, f"must be at most {PLUGIN_RELEASE_NOTES_MAX_CHARS} characters")


def _allowed_domain_error(raw: Any) -> str | None:
    if type(raw) is not str:
        return "must be a string"
    if raw == "" or raw != raw.strip():
        return "must be a domain without surrounding whitespace"
    lower = raw.lower()
    wildcard = lower.startswith("*.")
    host = lower[2:] if wildcard else lower
    if host == "" or len(host) > 253 or DOMAIN_CHARS_RE.fullmatch(host) is None:
        return "must be a valid domain or wildcard domain"
    if host.startswith(".") or host.endswith(".") or ".." in host:
        return "must be a valid domain or wildcard domain"
    labels = host.split(".")
    if wildcard and len(labels) < 2:
        return "wildcard domains must contain at least two labels"
    if any(len(label) > 63 or DOMAIN_LABEL_RE.fullmatch(label) is None for label in labels):
        return "must be a valid domain or wildcard domain"
    return None


def _validate_primitive(value: Any, path: str) -> None:
    if type(value) in (str, bool, int):
        return
    if type(value) is float and value == value and abs(value) != float("inf"):
        return
    _fail(path, "must be a string, number, or boolean")


def _validate_default_value(field_type: str, value: Any, path: str) -> None:
    if field_type in ("text", "secret", "select", "action_link"):
        if type(value) is not str:
            _fail(path, f"does not match the field type '{field_type}'")
        return
    if field_type in ("secret_list", "multi_select"):
        values = _expect_array(value, path)
        if any(type(item) is not str for item in values):
            _fail(path, f"does not match the field type '{field_type}'")
        return
    if field_type == "switch":
        if type(value) is not bool:
            _fail(path, "does not match the field type 'switch'")
        return
    if field_type in ("int", "slider"):
        if type(value) is bool or type(value) not in (int, float):
            _fail(path, f"does not match the field type '{field_type}'")
        if type(value) is float and not (value == value and abs(value) != float("inf")):
            _fail(path, "contains an unsupported value")
        return
    _fail(path, "contains an unsupported value")


def _validate_config_field(field: Any, path: str, all_keys: set[str]) -> None:
    if not _is_plain_dict(field):
        _fail(path, "must be a JSON object")
    field_type = _expect_string(_required(field, "type", f"{path}.type"), f"{path}.type")
    if field_type not in FIELD_TYPES:
        _fail(f"{path}.type", "is not a supported config field type")
    _validate_localized(_required(field, "label", f"{path}.label"), f"{path}.label", True)
    if "description" in field:
        _validate_localized(field["description"], f"{path}.description", False)
    if "placeholder" in field:
        _validate_localized(field["placeholder"], f"{path}.placeholder", False)
    if "role" in field:
        role = field["role"]
        if type(role) is not str or role not in FIELD_ROLES:
            _fail(f"{path}.role", "is not a supported config field role")
    if "required" in field:
        _expect_bool(field["required"], f"{path}.required")
    if "defaultValue" in field:
        _validate_default_value(field_type, field["defaultValue"], f"{path}.defaultValue")
    if "multiline" in field:
        _expect_bool(field["multiline"], f"{path}.multiline")
    if "regex" in field:
        pattern = _expect_string(field["regex"], f"{path}.regex", allow_blank=True)
        try:
            re.compile(pattern)
        except re.error as error:
            raise SyncError(f"{path}.regex: must be a valid regular expression") from error
    if "options" in field:
        options = _expect_array(field["options"], f"{path}.options")
        seen_values: set[str] = set()
        for index, option in enumerate(options):
            option_path = f"{path}.options[{index}]"
            if not _is_plain_dict(option):
                _fail(option_path, "must be a JSON object")
            value = _expect_string(
                _required(option, "value", f"{option_path}.value"),
                f"{option_path}.value",
            )
            if value in seen_values:
                _fail(f"{option_path}.value", "must be unique within options")
            seen_values.add(value)
            _validate_localized(
                _required(option, "label", f"{option_path}.label"),
                f"{option_path}.label",
                True,
            )
            if "description" in option:
                _validate_localized(
                    option["description"], f"{option_path}.description", False
                )
    if "allowCustom" in field:
        _expect_bool(field["allowCustom"], f"{path}.allowCustom")
    if "customPlaceholder" in field:
        _validate_localized(
            field["customPlaceholder"], f"{path}.customPlaceholder", False
        )
    if "maxSelection" in field:
        if _expect_int(field["maxSelection"], f"{path}.maxSelection") <= 0:
            _fail(f"{path}.maxSelection", "must be greater than 0")
    if field_type == "slider":
        minimum, maximum, step, initial = (
            _required(field, key, f"{path}.{key}")
            for key in ("min", "max", "step", "defaultValue")
        )
        for key, value in zip(("min", "max", "step", "defaultValue"), (minimum, maximum, step, initial)):
            _validate_default_value("slider", value, f"{path}.{key}")
        if step <= 0:
            _fail(path, "slider range must have 1 to 10000 whole steps")
        intervals = (maximum - minimum) / step
        if not 1 - 1e-8 <= intervals <= 10_000 + 1e-8 or abs(intervals - round(intervals)) > 1e-8:
            _fail(path, "slider range must have 1 to 10000 whole steps")
        if not minimum <= initial <= maximum:
            _fail(f"{path}.defaultValue", "must be in the slider range")
    else:
        minimum = _expect_int(field["min"], f"{path}.min") if "min" in field else None
        maximum = _expect_int(field["max"], f"{path}.max") if "max" in field else None
        if minimum is not None and maximum is not None and minimum > maximum:
            _fail(f"{path}.min", "must be less than or equal to max")
        if "step" in field and _expect_int(field["step"], f"{path}.step") <= 0:
            _fail(f"{path}.step", "must be greater than 0")
    if "explainer" in field:
        explainer = field["explainer"]
        explainer_path = f"{path}.explainer"
        if not _is_plain_dict(explainer):
            _fail(explainer_path, "must be a JSON object")
        if "title" in explainer:
            _validate_localized(explainer["title"], f"{explainer_path}.title", True)
        _validate_localized(
            _required(explainer, "offDesc", f"{explainer_path}.offDesc"),
            f"{explainer_path}.offDesc",
            True,
        )
        _validate_localized(
            _required(explainer, "onDesc", f"{explainer_path}.onDesc"),
            f"{explainer_path}.onDesc",
            True,
        )
    if "url" in field:
        _validate_localized(field["url"], f"{path}.url", False)
    if "visibleWhen" in field:
        branches = field["visibleWhen"]
        condition_path = f"{path}.visibleWhen"
        if isinstance(branches, list):
            for index, condition in enumerate(branches):
                _validate_condition(condition, f"{condition_path}[{index}]", all_keys)
        else:
            _validate_condition(branches, condition_path, all_keys)
    if "maxSelectionWhen" in field:
        limit = field["maxSelectionWhen"]
        limit_path = f"{path}.maxSelectionWhen"
        if field_type != "multi_select":
            _fail(limit_path, "requires a multi_select field")
        if not _is_plain_dict(limit):
            _fail(limit_path, "must be a JSON object")
        count_path = f"{limit_path}.count"
        if _expect_int(_required(limit, "count", count_path), count_path) <= 0:
            _fail(count_path, "must be greater than 0")
        when_path = f"{limit_path}.when"
        _validate_condition(_required(limit, "when", when_path), when_path, all_keys)


def _validate_condition_branches(value: Any, path: str, all_keys: set[str]) -> None:
    if isinstance(value, list):
        for index, condition in enumerate(value):
            _validate_condition(condition, f"{path}[{index}]", all_keys)
    else:
        _validate_condition(value, path, all_keys)


def _validate_native_voice_edit(
    value: Any, path: str, config_keys: set[str], capabilities: set[str]
) -> None:
    if not _is_plain_dict(value):
        _fail(path, "must be a JSON object")
    if "voice_edit_native" not in capabilities:
        _fail(path, 'requires capability "voice_edit_native"')
    if "when" in value:
        _validate_condition_branches(value["when"], f"{path}.when", config_keys)
    if "maxSourceBytes" in value:
        max_source_bytes = _expect_int(
            value["maxSourceBytes"], f"{path}.maxSourceBytes"
        )
        if max_source_bytes <= 0:
            _fail(f"{path}.maxSourceBytes", "must be a positive integer")


def _validate_hotword_sync(
    value: Any,
    path: str,
    config_keys: set[str],
    capabilities: set[str],
    runtime: str,
) -> None:
    if runtime != "js":
        _fail(path, 'is only supported when runtime is "js"')
    if "precompiled_hotwords" not in capabilities:
        _fail(path, 'requires capability "precompiled_hotwords"')
    if not _is_plain_dict(value):
        _fail(path, "must be a JSON object")
    scope_path = f"{path}.scopeConfigKeys"
    scope_config_keys = _expect_array(
        _required(value, "scopeConfigKeys", scope_path), scope_path
    )
    if not scope_config_keys:
        _fail(scope_path, "must not be empty")
    seen_keys: set[str] = set()
    for index, item in enumerate(scope_config_keys):
        item_path = f"{scope_path}[{index}]"
        key = _expect_string(item, item_path)
        if key not in config_keys:
            _fail(item_path, "must reference a key declared in configSchema")
        if key in seen_keys:
            _fail(item_path, "must not contain duplicate keys")
        seen_keys.add(key)
    if "maxWords" in value:
        max_words = _expect_int(value["maxWords"], f"{path}.maxWords")
        if max_words <= 0:
            _fail(f"{path}.maxWords", "must be greater than 0")
    if "when" in value:
        _validate_condition_branches(value["when"], f"{path}.when", config_keys)


def _validate_hotwords_spec(
    value: Any, path: str, config_keys: set[str], capabilities: set[str]
) -> None:
    if not _is_plain_dict(value):
        _fail(path, "must be a JSON object")
    if "hotwords" not in capabilities:
        _fail(path, 'requires capability "hotwords"')
    if "when" in value:
        _validate_condition_branches(value["when"], f"{path}.when", config_keys)
    if "maxWords" in value:
        max_words = _expect_int(value["maxWords"], f"{path}.maxWords")
        if max_words <= 0:
            _fail(f"{path}.maxWords", "must be greater than 0")


def _validate_context_input_spec(
    value: Any, path: str, config_keys: set[str], capabilities: set[str]
) -> None:
    if not _is_plain_dict(value):
        _fail(path, "must be a JSON object")
    if "context_prompt" not in capabilities:
        _fail(path, 'requires capability "context_prompt"')
    if "when" in value:
        _validate_condition_branches(value["when"], f"{path}.when", config_keys)
    if "maxChars" in value:
        max_chars = _expect_int(value["maxChars"], f"{path}.maxChars")
        if max_chars <= 0:
            _fail(f"{path}.maxChars", "must be greater than 0")


def _validate_recorded_audio_replay(
    value: Any, path: str, config_keys: set[str], capabilities: set[str]
) -> None:
    if not _is_plain_dict(value):
        _fail(path, "must be a JSON object")
    if "defaultMode" in value:
        mode = _expect_string(value["defaultMode"], f"{path}.defaultMode")
        if mode not in RECORDED_AUDIO_REPLAY_DEFAULT_MODES:
            _fail(
                f"{path}.defaultMode",
                'must be "direct_file", "replay_stream", or "unsupported"',
            )
        if mode == "replay_stream" and "streaming" not in capabilities:
            _fail(
                f"{path}.defaultMode",
                'requires capability "streaming" for "replay_stream"',
            )
    if "defaultNotice" in value:
        _validate_localized(value["defaultNotice"], f"{path}.defaultNotice", False)
    if "rules" in value:
        rules = _expect_array(value["rules"], f"{path}.rules")
        for index, rule in enumerate(rules):
            rule_path = f"{path}.rules[{index}]"
            if not _is_plain_dict(rule):
                _fail(rule_path, "must be a JSON object")
            mode = _expect_string(
                _required(rule, "mode", f"{rule_path}.mode"), f"{rule_path}.mode"
            )
            if mode not in RECORDED_AUDIO_REPLAY_MODES:
                _fail(
                    f"{rule_path}.mode",
                    'must be "direct_file", "replay_stream", "mapped_fallback", or "unsupported"',
                )
            if "when" in rule:
                _validate_condition_branches(
                    rule["when"], f"{rule_path}.when", config_keys
                )
            if "fallbackModel" in rule:
                if mode != "mapped_fallback":
                    _fail(
                        f"{rule_path}.fallbackModel",
                        'is only allowed when mode is "mapped_fallback"',
                    )
                _expect_string(
                    rule["fallbackModel"], f"{rule_path}.fallbackModel"
                )
            elif mode == "mapped_fallback":
                _fail(
                    f"{rule_path}.fallbackModel",
                    'is required when mode is "mapped_fallback"',
                )
            if "fallbackModelLabel" in rule:
                _validate_localized(
                    rule["fallbackModelLabel"],
                    f"{rule_path}.fallbackModelLabel",
                    False,
                )
            if "notice" in rule:
                _validate_localized(
                    rule["notice"], f"{rule_path}.notice", False
                )
            if mode == "replay_stream" and "streaming" not in capabilities:
                _fail(
                    f"{rule_path}.mode",
                    'requires capability "streaming" for "replay_stream"',
                )


def _validate_condition(condition: Any, condition_path: str, all_keys: set[str]) -> None:
    if not _is_plain_dict(condition):
        _fail(condition_path, "must be a JSON object")
    field_key = _expect_string(
        _required(condition, "field", f"{condition_path}.field"),
        f"{condition_path}.field",
    )
    if field_key not in all_keys:
        _fail(
            f"{condition_path}.field",
            "must reference a key declared in configSchema",
        )
    if "equals" in condition:
        _validate_primitive(condition["equals"], f"{condition_path}.equals")
    if "notEquals" in condition:
        _validate_primitive(condition["notEquals"], f"{condition_path}.notEquals")
    if "in" in condition:
        values = _expect_array(condition["in"], f"{condition_path}.in")
        for index, item in enumerate(values):
            _validate_primitive(item, f"{condition_path}.in[{index}]")
    if "custom" in condition:
        _expect_bool(condition["custom"], f"{condition_path}.custom")


def validate_manifest(manifest: Any, label: str = "manifest") -> tuple[str, str]:
    if not _is_plain_dict(manifest):
        _fail(label, "must be a plain JSON object")
    root = label
    plugin_id = validate_plugin_id(_required(manifest, "id", f"{root}.id"), f"{root}.id")
    if plugin_id in NATIVE_RESERVED_IDS:
        _fail(f"{root}.id", f"'{plugin_id}' is reserved by a native built-in provider")
    if "pluginType" in manifest and manifest["pluginType"] != "asr":
        _fail(f"{root}.pluginType", 'must be "asr"')
    runtime = "js"
    if "runtime" in manifest:
        runtime = _expect_string(manifest["runtime"], f"{root}.runtime")
        if runtime not in PLUGIN_RUNTIMES:
            _fail(f"{root}.runtime", 'must be "js" or "local_sherpa"')
    if "legacyIds" in manifest:
        legacy_ids = _expect_array(manifest["legacyIds"], f"{root}.legacyIds")
        seen_legacy: set[str] = set()
        for index, item in enumerate(legacy_ids):
            item_path = f"{root}.legacyIds[{index}]"
            legacy_id = validate_plugin_id(item, item_path)
            if legacy_id == plugin_id:
                _fail(item_path, "cannot repeat the canonical id")
            if legacy_id in seen_legacy:
                _fail(item_path, "must be unique")
            seen_legacy.add(legacy_id)
    _validate_localized(_required(manifest, "name", f"{root}.name"), f"{root}.name", True)
    if "description" in manifest:
        _validate_localized(manifest["description"], f"{root}.description", False)
    if "releaseNotes" in manifest:
        _validate_localized_release_notes(manifest["releaseNotes"], f"{root}.releaseNotes")
    if "author" in manifest and type(manifest["author"]) is not str:
        _fail(f"{root}.author", "must be a string")
    if "homepage" in manifest and type(manifest["homepage"]) is not str:
        _fail(f"{root}.homepage", "must be a string")
    if "updateUrl" in manifest:
        update_url_path = f"{root}.updateUrl"
        update_url = _expect_string(manifest["updateUrl"], update_url_path)
        try:
            parsed_update_url = urlsplit(update_url.strip())
            update_host = parsed_update_url.hostname
        except ValueError:
            _fail(update_url_path, "must be a valid HTTPS plugin script URL without credentials or fragment")
        if parsed_update_url.scheme.lower() != "https" or not update_host:
            _fail(update_url_path, "must be a valid HTTPS plugin script URL without credentials or fragment")
        if parsed_update_url.username not in (None, "") or parsed_update_url.password not in (None, ""):
            _fail(update_url_path, "must be a valid HTTPS plugin script URL without credentials or fragment")
        if parsed_update_url.fragment:
            _fail(update_url_path, "must be a valid HTTPS plugin script URL without credentials or fragment")
    if "icon" in manifest:
        _validate_icon(manifest["icon"], f"{root}.icon")
    version = _expect_string(
        _required(manifest, "version", f"{root}.version"), f"{root}.version"
    )
    if SEMVER_RE.fullmatch(version) is None:
        _fail(f"{root}.version", "must be a valid SemVer version")
    min_api_version = _expect_int(
        _required(manifest, "minApiVersion", f"{root}.minApiVersion"),
        f"{root}.minApiVersion",
    )
    if min_api_version != PLUGIN_API_VERSION:
        _fail(
            f"{root}.minApiVersion",
            f"must equal the supported plugin API version {PLUGIN_API_VERSION}",
        )
    if "tags" in manifest:
        tags = _expect_array(manifest["tags"], f"{root}.tags")
        for index, tag in enumerate(tags):
            if type(tag) is not str or tag not in DISPLAY_TAGS:
                _fail(f"{root}.tags[{index}]", "is not a supported display tag")
    capabilities = _expect_array(
        _required(manifest, "capabilities", f"{root}.capabilities"),
        f"{root}.capabilities",
    )
    for index, capability in enumerate(capabilities):
        if type(capability) is not str or capability not in CAPABILITIES:
            _fail(f"{root}.capabilities[{index}]", "is not a supported capability")
    capability_set = set(capabilities)
    allowed_domains = _expect_array(
        _required(manifest, "allowedDomains", f"{root}.allowedDomains"),
        f"{root}.allowedDomains",
    )
    for index, domain in enumerate(allowed_domains):
        message = _allowed_domain_error(domain)
        if message is not None:
            _fail(f"{root}.allowedDomains[{index}]", message)
    if "allowUserConfiguredEndpointHost" in manifest:
        _expect_bool(
            manifest["allowUserConfiguredEndpointHost"],
            f"{root}.allowUserConfiguredEndpointHost",
        )
    if "batchAudioFormat" in manifest:
        batch_format = manifest["batchAudioFormat"]
        if type(batch_format) is not str or batch_format not in AUDIO_FORMATS:
            _fail(f"{root}.batchAudioFormat", "is not a supported audio format")
    if "streamSampleRate" in manifest:
        rate = _expect_int(
            manifest["streamSampleRate"], f"{root}.streamSampleRate"
        )
        if rate not in (16000, 24000):
            _fail(f"{root}.streamSampleRate", "must be 16000 or 24000")
    if "streamFrameMs" in manifest:
        frame_ms = _expect_int(manifest["streamFrameMs"], f"{root}.streamFrameMs")
        if frame_ms < 40 or frame_ms > 500:
            _fail(f"{root}.streamFrameMs", "must be between 40 and 500")
    if "logRedaction" in manifest:
        redaction = manifest["logRedaction"]
        redaction_path = f"{root}.logRedaction"
        if not _is_plain_dict(redaction):
            _fail(redaction_path, "must be a JSON object")
        if "redactPath" in redaction:
            _expect_bool(redaction["redactPath"], f"{redaction_path}.redactPath")
        if "redactErrorBody" in redaction:
            _expect_bool(
                redaction["redactErrorBody"], f"{redaction_path}.redactErrorBody"
            )
        if "sensitiveHeaders" in redaction:
            headers = _expect_array(
                redaction["sensitiveHeaders"], f"{redaction_path}.sensitiveHeaders"
            )
            for index, header in enumerate(headers):
                header_path = f"{redaction_path}.sensitiveHeaders[{index}]"
                normalized = _expect_string(header, header_path).lower()
                if HEADER_NAME_RE.fullmatch(normalized) is None:
                    _fail(header_path, "must be a valid HTTP header name")
    schema = _expect_array(
        _required(manifest, "configSchema", f"{root}.configSchema"),
        f"{root}.configSchema",
    )
    keys: set[str] = set()
    field_keys: list[str] = []
    for index, field in enumerate(schema):
        field_path = f"{root}.configSchema[{index}]"
        if not _is_plain_dict(field):
            _fail(field_path, "must be a JSON object")
        key = _expect_string(
            _required(field, "key", f"{field_path}.key"), f"{field_path}.key"
        )
        if key in keys:
            _fail(f"{field_path}.key", "must be unique within configSchema")
        keys.add(key)
        field_keys.append(key)
    for index, field in enumerate(schema):
        _validate_config_field(field, f"{root}.configSchema[{index}]", keys)
    if "nativeVoiceEdit" in manifest:
        _validate_native_voice_edit(
            manifest["nativeVoiceEdit"],
            f"{root}.nativeVoiceEdit",
            keys,
            capability_set,
        )
    if "recordedAudioReplay" in manifest:
        _validate_recorded_audio_replay(
            manifest["recordedAudioReplay"],
            f"{root}.recordedAudioReplay",
            keys,
            capability_set,
        )
    if "hotwordSync" in manifest:
        _validate_hotword_sync(
            manifest["hotwordSync"],
            f"{root}.hotwordSync",
            keys,
            capability_set,
            runtime,
        )
    if "hotwords" in manifest:
        _validate_hotwords_spec(
            manifest["hotwords"],
            f"{root}.hotwords",
            keys,
            capability_set,
        )
    if "contextInput" in manifest:
        _validate_context_input_spec(
            manifest["contextInput"],
            f"{root}.contextInput",
            keys,
            capability_set,
        )
    if "localSherpa" in manifest:
        if runtime != "local_sherpa":
            _fail(f"{root}.localSherpa", 'requires runtime "local_sherpa"')
        _validate_local_sherpa(manifest["localSherpa"], f"{root}.localSherpa", keys)
    elif runtime == "local_sherpa":
        _fail(f"{root}.localSherpa", 'is required when runtime is "local_sherpa"')
    return plugin_id, version


def _expect_positive_number(value: Any, path: str) -> float:
    if type(value) is bool or type(value) not in (int, float):
        _fail(path, "must be a positive number")
    number = float(value)
    if not math.isfinite(number) or number <= 0:
        _fail(path, "must be a positive number")
    return number


def _validate_safe_path(value: Any, path: str, allow_dot: bool) -> None:
    text = _expect_string(value, path)
    if allow_dot and text == ".":
        return
    if (
        text.startswith("/")
        or "\\" in text
        or ":" in text
        or any(ord(ch) < 0x20 for ch in text)
    ):
        _fail(path, "must be a safe relative path")
    parts = text.split("/")
    if any(part in ("", ".", "..") for part in parts):
        _fail(path, "must be a safe relative path")
    if any(SAFE_ASSET_SEGMENT_RE.fullmatch(part) is None for part in parts):
        _fail(path, "contains unsupported path characters")


def _validate_file_name(value: Any, path: str) -> None:
    text = _expect_string(value, path)
    if text in (".", "..") or "/" in text or "\\" in text:
        _fail(path, "must be a file name without path separators")


def _validate_unique_non_blank_strings(values: list[Any], path: str, label: str) -> None:
    seen: set[str] = set()
    for index, item in enumerate(values):
        item_path = f"{path}[{index}]"
        text = _expect_string(item, item_path)
        if text in seen:
            _fail(item_path, f"must be a unique {label}")
        seen.add(text)


def _validate_extra_sherpa_fields(value: Any, path: str) -> None:
    if not _is_plain_dict(value):
        _fail(path, "must be a JSON object")
    for key, item in value.items():
        if type(key) is not str or key.strip() == "":
            _fail(path, "field names must not be blank")
        if not (
            type(item) in (str, bool, int)
            or (type(item) is float and math.isfinite(item))
        ):
            _fail(f"{path}.{key}", "must be a string, number, or boolean")


def _validate_local_sherpa(value: Any, path: str, config_keys: set[str]) -> None:
    if not _is_plain_dict(value):
        _fail(path, "must be a JSON object")
    _expect_string(_required(value, "family", f"{path}.family"), f"{path}.family")

    engine = "offline_sherpa"
    if "engine" in value:
        engine = _expect_string(value["engine"], f"{path}.engine")
        if engine not in SHERPA_ENGINES:
            _fail(f"{path}.engine", 'must be "offline_sherpa" or "x_asr_streaming"')
    requires_offline_fields = engine == "offline_sherpa"

    class_path = f"{path}.familyConfigClass"
    if requires_offline_fields or "familyConfigClass" in value:
        family_class = _expect_string(
            _required(value, "familyConfigClass", class_path), class_path
        )
        if CLASS_NAME_RE.fullmatch(family_class) is None:
            _fail(class_path, "must be a fully qualified Java class name")

    props_path = f"{path}.modelConfigProperty"
    if requires_offline_fields or "modelConfigProperty" in value:
        properties = _expect_array(
            _required(value, "modelConfigProperty", props_path), props_path
        )
        if not properties:
            _fail(props_path, "must contain at least one property name")
        _validate_unique_non_blank_strings(properties, props_path, "property name")

    storage_path = f"{path}.storageRoot"
    storage_root = _expect_string(
        _required(value, "storageRoot", storage_path), storage_path
    )
    if storage_root in (".", "..") or any(ch in storage_root for ch in ("\\", "/", ":")):
        _fail(storage_path, "must be a single safe directory name")
    _validate_safe_path(storage_root, storage_path, False)

    if "variantConfigKey" in value:
        _expect_string(value["variantConfigKey"], f"{path}.variantConfigKey")
    if "supportsPseudoStreaming" in value:
        _expect_bool(value["supportsPseudoStreaming"], f"{path}.supportsPseudoStreaming")
    if "supportsZipImport" in value:
        _expect_bool(value["supportsZipImport"], f"{path}.supportsZipImport")
    if "missingModelMessage" in value:
        _validate_localized(value["missingModelMessage"], f"{path}.missingModelMessage", True)

    if "legacyCleanupPaths" in value:
        cleanup_path = f"{path}.legacyCleanupPaths"
        paths = _expect_array(value["legacyCleanupPaths"], cleanup_path)
        seen: set[str] = set()
        for index, item in enumerate(paths):
            item_path = f"{cleanup_path}[{index}]"
            _validate_safe_path(item, item_path, False)
            if item in seen:
                _fail(item_path, "must be unique")
            seen.add(item)

    if "runtimeConfigKeys" in value:
        runtime_keys_path = f"{path}.runtimeConfigKeys"
        runtime_keys = value["runtimeConfigKeys"]
        if not _is_plain_dict(runtime_keys):
            _fail(runtime_keys_path, "must be a JSON object")
        for key, raw in runtime_keys.items():
            key_path = f"{runtime_keys_path}.{key}"
            if type(key) is not str or key not in SHERPA_RUNTIME_CONFIG_KEYS:
                _fail(key_path, "is not a supported runtime config key mapping")
            config_key = _expect_string(raw, key_path)
            if config_key not in config_keys:
                _fail(key_path, f"must reference a key declared in configSchema ('{config_key}')")

    if "finalizeText" in value:
        finalize_path = f"{path}.finalizeText"
        finalize = value["finalizeText"]
        if not _is_plain_dict(finalize):
            _fail(finalize_path, "must be a JSON object")
        if "chineseItnConfigKey" in finalize:
            config_key = _expect_string(
                finalize["chineseItnConfigKey"], f"{finalize_path}.chineseItnConfigKey"
            )
            if config_key not in config_keys:
                _fail(
                    f"{finalize_path}.chineseItnConfigKey",
                    f"must reference a key declared in configSchema ('{config_key}')",
                )
        if "offlinePunctuation" in finalize:
            _expect_bool(
                finalize["offlinePunctuation"], f"{finalize_path}.offlinePunctuation"
            )

    variants_path = f"{path}.variants"
    variants = _expect_array(_required(value, "variants", variants_path), variants_path)
    if not variants:
        _fail(variants_path, "must contain at least one variant")
    variant_ids: set[str] = set()
    variant_slot_sets: list[set[str]] = []
    for index, variant in enumerate(variants):
        variant_path = f"{variants_path}[{index}]"
        if not _is_plain_dict(variant):
            _fail(variant_path, "must be a JSON object")
        variant_id = _expect_string(
            _required(variant, "id", f"{variant_path}.id"), f"{variant_path}.id"
        )
        if VARIANT_ID_RE.fullmatch(variant_id) is None:
            _fail(f"{variant_path}.id", "must match the model variant id format")
        if variant_id in variant_ids:
            _fail(f"{variant_path}.id", "must be unique")
        variant_ids.add(variant_id)
        _validate_localized(
            _required(variant, "label", f"{variant_path}.label"),
            f"{variant_path}.label",
            True,
        )
        if "subDir" in variant:
            _validate_safe_path(variant["subDir"], f"{variant_path}.subDir", True)
        if "legacySubDirs" in variant:
            legacy_path = f"{variant_path}.legacySubDirs"
            legacy_dirs = _expect_array(variant["legacySubDirs"], legacy_path)
            seen_dirs: set[str] = set()
            for dir_index, dir_value in enumerate(legacy_dirs):
                dir_path = f"{legacy_path}[{dir_index}]"
                _validate_safe_path(dir_value, dir_path, True)
                if dir_value in seen_dirs:
                    _fail(dir_path, "must be unique")
                seen_dirs.add(dir_value)
        url_path = f"{variant_path}.downloadUrl"
        download_url = _expect_string(
            _required(variant, "downloadUrl", url_path), url_path
        )
        if not (download_url.startswith("http://") or download_url.startswith("https://")):
            _fail(url_path, "must be a valid http(s) URL")
        if "estimatedSizeMb" in variant:
            _expect_positive_number(
                variant["estimatedSizeMb"], f"{variant_path}.estimatedSizeMb"
            )
        if "extraSherpaFields" in variant:
            _validate_extra_sherpa_fields(
                variant["extraSherpaFields"], f"{variant_path}.extraSherpaFields"
            )
        files_path = f"{variant_path}.files"
        files = _expect_array(_required(variant, "files", files_path), files_path)
        if not files:
            _fail(files_path, "must contain at least one file rule")
        slots: set[str] = set()
        for file_index, file_rule in enumerate(files):
            file_path = f"{files_path}[{file_index}]"
            if not _is_plain_dict(file_rule):
                _fail(file_path, "must be a JSON object")
            slot = _expect_string(
                _required(file_rule, "slot", f"{file_path}.slot"), f"{file_path}.slot"
            )
            if slot in slots:
                _fail(f"{file_path}.slot", "must be unique within the variant")
            slots.add(slot)
            _validate_file_name(
                _required(file_rule, "fileName", f"{file_path}.fileName"),
                f"{file_path}.fileName",
            )
            if "altFileNames" in file_rule:
                alt_path = f"{file_path}.altFileNames"
                alt_names = _expect_array(file_rule["altFileNames"], alt_path)
                seen_alt: set[str] = set()
                for alt_index, alt_name in enumerate(alt_names):
                    name_path = f"{alt_path}[{alt_index}]"
                    _validate_file_name(alt_name, name_path)
                    if alt_name in seen_alt:
                        _fail(name_path, "must be unique")
                    seen_alt.add(alt_name)
            has_constraint = False
            if "sizeBytes" in file_rule:
                has_constraint = True
                if _expect_int(file_rule["sizeBytes"], f"{file_path}.sizeBytes") <= 0:
                    _fail(f"{file_path}.sizeBytes", "must be greater than 0")
            if "minBytes" in file_rule:
                has_constraint = True
                if _expect_int(file_rule["minBytes"], f"{file_path}.minBytes") <= 0:
                    _fail(f"{file_path}.minBytes", "must be greater than 0")
            if "sha256" in file_rule:
                has_constraint = True
                digest = _expect_string(file_rule["sha256"], f"{file_path}.sha256")
                if SHA256_RE.fullmatch(digest) is None:
                    _fail(
                        f"{file_path}.sha256",
                        "must be lowercase 64-character SHA-256 hex",
                    )
            if not has_constraint:
                _fail(file_path, "must declare sizeBytes, minBytes, or sha256")
        variant_slot_sets.append(slots)

    if "variantAliases" in value:
        aliases_path = f"{path}.variantAliases"
        aliases = value["variantAliases"]
        if not _is_plain_dict(aliases):
            _fail(aliases_path, "must be a JSON object")
        for alias, target in aliases.items():
            alias_path = f"{aliases_path}.{alias}"
            if type(alias) is not str or alias.strip() == "":
                _fail(aliases_path, "alias keys must not be blank")
            target_id = _expect_string(target, alias_path)
            if target_id not in variant_ids:
                _fail(alias_path, f"must reference a declared variant id ('{target_id}')")

    bindings_path = f"{path}.bindings"
    if requires_offline_fields or "bindings" in value:
        bindings = _expect_array(_required(value, "bindings", bindings_path), bindings_path)
    else:
        bindings = []
    for index, binding in enumerate(bindings):
        binding_path = f"{bindings_path}[{index}]"
        if not _is_plain_dict(binding):
            _fail(binding_path, "must be a JSON object")
        target_path = f"{binding_path}.target"
        target = _expect_string(_required(binding, "target", target_path), target_path)
        if target not in SHERPA_FIELD_TARGETS:
            _fail(target_path, "is not a supported sherpa field target")
        fields_path = f"{binding_path}.fields"
        fields = _expect_array(_required(binding, "fields", fields_path), fields_path)
        if not fields:
            _fail(fields_path, "must contain at least one field name")
        _validate_unique_non_blank_strings(fields, fields_path, "field name")

        source_path = f"{binding_path}.source"
        source = _required(binding, "source", source_path)
        if not _is_plain_dict(source):
            _fail(source_path, "must be a JSON object")
        kind_path = f"{source_path}.kind"
        kind = _expect_string(_required(source, "kind", kind_path), kind_path)
        if kind not in SHERPA_SOURCE_KINDS:
            _fail(kind_path, "is not a supported sherpa binding source kind")
        referenced_slot: str | None = None
        if kind == "file":
            referenced_slot = _expect_string(
                _required(source, "slot", f"{source_path}.slot"),
                f"{source_path}.slot",
            )
        elif kind == "dir":
            if "slot" in source:
                referenced_slot = _expect_string(source["slot"], f"{source_path}.slot")
            if "relativePath" in source:
                _validate_safe_path(
                    source["relativePath"], f"{source_path}.relativePath", True
                )
        elif kind == "config":
            key_path = f"{source_path}.key"
            config_key = _expect_string(
                _required(source, "key", key_path), key_path
            )
            if config_key not in config_keys:
                _fail(key_path, f"must reference a key declared in configSchema ('{config_key}')")
        elif kind == "const":
            const_path = f"{source_path}.value"
            const_value = _required(source, "value", const_path)
            if not (
                type(const_value) in (str, bool)
                or (
                    type(const_value) in (int, float)
                    and math.isfinite(float(const_value))
                )
            ):
                _fail(const_path, "must be a string, number, or boolean")
        # "hotwords" carries no extra source fields; its value comes from the session context.
        if "cast" in binding:
            cast = binding["cast"]
            if type(cast) is not str or cast not in SHERPA_CASTS:
                _fail(f"{binding_path}.cast", "is not a supported cast")
        if "omitIfBlank" in binding:
            _expect_bool(binding["omitIfBlank"], f"{binding_path}.omitIfBlank")
        if referenced_slot is not None:
            for variant_index, slots in enumerate(variant_slot_sets):
                if referenced_slot not in slots:
                    _fail(
                        f"{binding_path}.source",
                        f"references file slot '{referenced_slot}' missing from "
                        f"{variants_path}[{variant_index}].files",
                    )


def validate_alias_ownership(plugins: list[tuple[str, dict[str, Any]]]) -> None:
    owners: dict[str, str] = {}
    for plugin_id, manifest in plugins:
        aliases = [plugin_id]
        legacy_ids = manifest.get("legacyIds", [])
        if legacy_ids:
            aliases.extend(legacy_ids)
        for alias in aliases:
            normalized = alias.strip().lower()
            registry_owner = LEGACY_ALIAS_OWNERS.get(normalized)
            if registry_owner is not None and registry_owner != plugin_id:
                raise SyncError(
                    f"manifest {plugin_id}: alias '{alias}' belongs to registry provider "
                    f"'{registry_owner}'"
                )
            existing = owners.get(normalized)
            if existing is not None and existing != plugin_id:
                raise SyncError(
                    f"manifest {plugin_id}: alias '{alias}' is already owned by plugin '{existing}'"
                )
            owners[normalized] = plugin_id


def _safe_relative_parts(rel: Any, label: str) -> tuple[str, ...]:
    if type(rel) is not str or rel == "":
        raise SyncError(f"{label}: must be a non-empty relative path")
    if (
        rel.startswith("/")
        or rel.startswith("\\")
        or "\\" in rel
        or ":" in rel
        or any(ord(ch) < 0x20 for ch in rel)
    ):
        raise SyncError(f"{label}: must be a safe relative path")
    parts = PurePosixPath(rel).parts
    if not parts or any(part in ("", ".", "..") for part in parts):
        raise SyncError(f"{label}: must be a safe relative path")
    if any(SAFE_ASSET_SEGMENT_RE.fullmatch(part) is None for part in parts):
        raise SyncError(f"{label}: contains unsupported path characters")
    return parts


def _validate_bundled_icon(value: Any, path: str) -> dict[str, str]:
    if not _is_plain_dict(value):
        _fail(path, "must be a JSON object")
    for key in value:
        if key not in ("light", "dark"):
            _fail(f"{path}.{key}", "is not a supported bundled icon field")
    if "light" not in value:
        _fail(f"{path}.light", "is required")
    normalized: dict[str, str] = {}
    for tone in ("light", "dark"):
        if tone not in value:
            continue
        rel = value[tone]
        if type(rel) is not str:
            _fail(f"{path}.{tone}", "must be a string")
        try:
            parts = _safe_relative_parts(rel, f"{path}.{tone}")
        except SyncError as error:
            raise SyncError(f"{path}.{tone}: must be a safe path under icons/ ending with .webp") from error
        if len(parts) != 2 or parts[0] != "icons" or not parts[1].endswith(".webp"):
            _fail(f"{path}.{tone}", "must be a safe path under icons/ ending with .webp")
        normalized[tone] = rel
    return normalized


def _previous_generated_icon_rel(icon_rel: Any) -> str | None:
    try:
        parts = _safe_relative_parts(icon_rel, "previous lock bundledIcon")
    except SyncError:
        return None
    if len(parts) != 2 or parts[0] != "icons" or not parts[1].endswith(".webp"):
        return None
    return f"icons/{parts[1]}"


def _read_icon_bytes(path: Path, label: str) -> bytes:
    if not path.is_file():
        raise SyncError(f"{label}: file is missing")
    data = path.read_bytes()
    if len(data) == 0:
        raise SyncError(f"{label}: icon must not be empty")
    return data


def _resolve_under(root: Path, rel: str, label: str) -> Path:
    parts = _safe_relative_parts(rel, label)
    candidate = root.joinpath(*parts)
    root_resolved = root.resolve()
    try:
        candidate.resolve().relative_to(root_resolved)
    except ValueError as error:
        raise SyncError(f"{label}: path escapes root") from error
    if candidate.is_symlink() or any(
        root.joinpath(*parts[:index]).is_symlink() for index in range(1, len(parts))
    ):
        raise SyncError(f"{label}: symbolic links are not allowed")
    return candidate


def _read_script_bytes(path: Path, label: str) -> bytes:
    if not path.is_file():
        raise SyncError(f"{label}: file is missing")
    data = path.read_bytes()
    if len(data) == 0:
        raise SyncError(f"{label}: script must not be empty")
    if len(data) > PLUGIN_SOURCE_MAX_BYTES:
        raise SyncError(
            f"{label}: script is {len(data)} bytes, exceeding the host limit of "
            f"{PLUGIN_SOURCE_MAX_BYTES} bytes"
        )
    try:
        data.decode("utf-8")
    except UnicodeDecodeError as error:
        raise SyncError(f"{label}: script must be valid UTF-8") from error
    return data


def load_dist_plugins(dist_dir: Path) -> list[DistPlugin]:
    if not dist_dir.is_dir():
        raise SyncError(f"dist directory does not exist: {dist_dir}")
    index_path = dist_dir / LOCAL_INDEX_FILENAME
    if not index_path.is_file():
        raise SyncError(f"missing local build index: {index_path}")
    index = parse_json_strict(index_path.read_bytes(), str(index_path))
    if not _is_plain_dict(index):
        raise SyncError("local-index.json must be a JSON object")
    if type(index.get("schemaVersion")) is not int or index.get("schemaVersion") != 1:
        raise SyncError("local-index.json schemaVersion must be 1")
    if index.get("kind") != LOCAL_INDEX_KIND:
        raise SyncError(
            f"local-index.json kind must be '{LOCAL_INDEX_KIND}' (online release indexes "
            "and signatures are not supported by this local sync)"
        )
    entries = _expect_array(index.get("plugins"), "local-index.json.plugins")
    result: list[DistPlugin] = []
    seen_ids: set[str] = set()
    for entry_index, entry in enumerate(entries):
        label = f"local-index.json.plugins[{entry_index}]"
        if not _is_plain_dict(entry):
            raise SyncError(f"{label}: must be a JSON object")
        for key in (
            "id",
            "version",
            "script",
            "sha256",
            "manifest",
            "manifestSha256",
        ):
            if key not in entry:
                raise SyncError(f"{label}.{key}: is required")
        plugin_id = validate_plugin_id(entry["id"], f"{label}.id")
        if plugin_id in seen_ids:
            raise SyncError(f"{label}.id: duplicate plugin id '{plugin_id}'")
        seen_ids.add(plugin_id)
        version = _expect_string(entry["version"], f"{label}.version")
        if SEMVER_RE.fullmatch(version) is None:
            raise SyncError(f"{label}.version: must be a valid SemVer version")
        script_rel = _expect_string(entry["script"], f"{label}.script")
        expected_script_rel = f"plugins/{plugin_id}-{version}.bibi-asr.js"
        if script_rel != expected_script_rel:
            raise SyncError(
                f"{label}.script: must be '{expected_script_rel}' for plugin "
                f"'{plugin_id}' {version}"
            )
        manifest_rel = _expect_string(entry["manifest"], f"{label}.manifest")
        expected_manifest_rel = f"manifests/{plugin_id}.json"
        if manifest_rel != expected_manifest_rel:
            raise SyncError(
                f"{label}.manifest: must be '{expected_manifest_rel}' for plugin "
                f"'{plugin_id}'"
            )
        expected_script_sha = _expect_string(entry["sha256"], f"{label}.sha256")
        if SHA256_RE.fullmatch(expected_script_sha) is None:
            raise SyncError(f"{label}.sha256: must be lowercase 64-character SHA-256 hex")
        expected_manifest_sha = _expect_string(
            entry["manifestSha256"], f"{label}.manifestSha256"
        )
        if SHA256_RE.fullmatch(expected_manifest_sha) is None:
            raise SyncError(
                f"{label}.manifestSha256: must be lowercase 64-character SHA-256 hex"
            )
        script_path = _resolve_under(dist_dir, script_rel, f"{label}.script")
        manifest_path = _resolve_under(dist_dir, manifest_rel, f"{label}.manifest")
        script_bytes = _read_script_bytes(script_path, f"{label}.script")
        actual_script_sha = sha256_hex(script_bytes)
        if actual_script_sha != expected_script_sha:
            raise SyncError(
                f"{label}.sha256: script digest mismatch for '{script_rel}' "
                f"(index {expected_script_sha}, actual {actual_script_sha})"
            )
        if not manifest_path.is_file():
            raise SyncError(f"{label}.manifest: file is missing")
        manifest_bytes = manifest_path.read_bytes()
        actual_manifest_sha = sha256_hex(manifest_bytes)
        if actual_manifest_sha != expected_manifest_sha:
            raise SyncError(
                f"{label}.manifestSha256: manifest digest mismatch for '{manifest_rel}' "
                f"(index {expected_manifest_sha}, actual {actual_manifest_sha})"
            )
        manifest = parse_json_strict(manifest_bytes, f"{label}.manifest")
        manifest_id, manifest_version = validate_manifest(
            manifest, f"manifest[{plugin_id}]"
        )
        if manifest_id != plugin_id:
            raise SyncError(
                f"{label}.id: '{plugin_id}' does not match manifest.id '{manifest_id}'"
            )
        if manifest_version != version:
            raise SyncError(
                f"{label}.version: '{version}' does not match manifest.version "
                f"'{manifest_version}'"
            )
        bundled_icon: dict[str, str] | None = None
        bundled_icon_bytes: dict[str, bytes] = {}
        if "bundledIcon" in entry:
            bundled_icon = _validate_bundled_icon(
                entry["bundledIcon"], f"{label}.bundledIcon"
            )
            for tone, icon_rel in bundled_icon.items():
                icon_path = _resolve_under(
                    dist_dir, icon_rel, f"{label}.bundledIcon.{tone}"
                )
                bundled_icon_bytes[icon_rel] = _read_icon_bytes(
                    icon_path, f"{label}.bundledIcon.{tone}"
                )
        result.append(
            DistPlugin(
                plugin_id=plugin_id,
                version=version,
                manifest=manifest,
                script_rel=script_rel,
                script_bytes=script_bytes,
                script_sha256=actual_script_sha,
                bundled_icon=bundled_icon,
                bundled_icon_bytes=bundled_icon_bytes,
            )
        )
    result.sort(key=lambda item: item.plugin_id)
    validate_alias_ownership([(item.plugin_id, item.manifest) for item in result])
    return result


def builtin_script_rel(plugin_id: str) -> str:
    return f"scripts/{plugin_id}.bibi-asr.js"


def previous_generated_script_parts(script_rel: Any) -> tuple[str, str] | None:
    try:
        parts = _safe_relative_parts(script_rel, "previous lock script")
    except SyncError:
        return None
    if len(parts) != 2 or parts[0] != "scripts":
        return None
    if not parts[1].endswith(".bibi-asr.js"):
        return None
    return parts


def build_lock(plugins: list[DistPlugin]) -> bytes:
    lock_entries = []
    for plugin in plugins:
        entry: dict[str, Any] = {
            "id": plugin.plugin_id,
            "version": plugin.version,
            "script": builtin_script_rel(plugin.plugin_id),
            "sha256": plugin.script_sha256,
            "manifest": plugin.manifest,
        }
        if plugin.bundled_icon is not None:
            entry["bundledIcon"] = plugin.bundled_icon
        lock_entries.append(entry)
    return dump_json(
        {
            "schemaVersion": LOCK_SCHEMA_VERSION,
            "plugins": lock_entries,
        }
    )


def validate_lock_tree(root_dir: Path, label: str) -> list[tuple[str, str, str]]:
    lock_path = root_dir / LOCK_FILENAME
    if not lock_path.is_file():
        raise SyncError(f"{label}: missing {LOCK_FILENAME}")
    lock = parse_json_strict(lock_path.read_bytes(), f"{label}/{LOCK_FILENAME}")
    if not _is_plain_dict(lock):
        raise SyncError(f"{label}: manifest-lock.json must be a JSON object")
    if type(lock.get("schemaVersion")) is not int or lock.get("schemaVersion") != 1:
        raise SyncError(f"{label}: manifest-lock.json schemaVersion must be 1")
    entries = _expect_array(lock.get("plugins"), f"{label}: manifest-lock.json.plugins")
    seen_ids: set[str] = set()
    manifests: list[tuple[str, dict[str, Any]]] = []
    summary: list[tuple[str, str, str]] = []
    for index, entry in enumerate(entries):
        entry_path = f"{label}: plugins[{index}]"
        if not _is_plain_dict(entry):
            raise SyncError(f"{entry_path}: must be a JSON object")
        manifest = entry.get("manifest")
        if not _is_plain_dict(manifest):
            raise SyncError(f"{entry_path}.manifest: must be a JSON object")
        manifest_id, manifest_version = validate_manifest(
            manifest, f"{entry_path}.manifest"
        )
        declared_id = entry.get("id")
        if declared_id is not None:
            if type(declared_id) is not str or declared_id != manifest_id:
                raise SyncError(f"{entry_path}.id: must match manifest.id '{manifest_id}'")
        declared_version = entry.get("version")
        if declared_version is not None:
            if type(declared_version) is not str or declared_version != manifest_version:
                raise SyncError(
                    f"{entry_path}.version: must match manifest.version '{manifest_version}'"
                )
        if manifest_id in seen_ids:
            raise SyncError(f"{entry_path}.manifest.id: duplicate plugin id '{manifest_id}'")
        seen_ids.add(manifest_id)
        manifests.append((manifest_id, manifest))
        script_rel = entry.get("script")
        if type(script_rel) is not str:
            raise SyncError(f"{entry_path}.script: must be a string")
        sha = entry.get("sha256")
        if type(sha) is not str or SHA256_RE.fullmatch(sha) is None:
            raise SyncError(
                f"{entry_path}.sha256: must be lowercase 64-character SHA-256 hex"
            )
        expected_script_rel = builtin_script_rel(manifest_id)
        if script_rel != expected_script_rel:
            raise SyncError(
                f"{entry_path}.script: must be '{expected_script_rel}'"
            )
        script_path = _resolve_under(root_dir, script_rel, f"{entry_path}.script")
        script_bytes = _read_script_bytes(script_path, f"{entry_path}.script")
        actual_sha = sha256_hex(script_bytes)
        if actual_sha != sha:
            raise SyncError(
                f"{entry_path}.sha256: digest mismatch (lock {sha}, actual {actual_sha})"
            )
        if "bundledIcon" in entry:
            bundled_icon = _validate_bundled_icon(
                entry["bundledIcon"], f"{entry_path}.bundledIcon"
            )
            for tone, icon_rel in bundled_icon.items():
                icon_path = _resolve_under(
                    root_dir, icon_rel, f"{entry_path}.bundledIcon.{tone}"
                )
                _read_icon_bytes(icon_path, f"{entry_path}.bundledIcon.{tone}")
        summary.append((manifest_id, manifest_version, actual_sha))
    validate_alias_ownership(manifests)
    return summary


def stage_builtin_plugins(
    plugins: list[DistPlugin], staging_root: Path
) -> tuple[bytes, dict[str, bytes], dict[str, bytes]]:
    lock_bytes = build_lock(plugins)
    staged_scripts: dict[str, bytes] = {}
    staged_icons: dict[str, bytes] = {}
    scripts_dir = staging_root / "scripts"
    scripts_dir.mkdir(parents=True, exist_ok=True)
    for plugin in plugins:
        script_rel = builtin_script_rel(plugin.plugin_id)
        staged_scripts[script_rel] = plugin.script_bytes
        (staging_root / script_rel).write_bytes(plugin.script_bytes)
        for icon_rel, icon_bytes in plugin.bundled_icon_bytes.items():
            existing = staged_icons.get(icon_rel)
            if existing is not None and existing != icon_bytes:
                raise SyncError(f"staging: conflicting icon bytes for '{icon_rel}'")
            staged_icons[icon_rel] = icon_bytes
    if staged_icons:
        icons_dir = staging_root / "icons"
        icons_dir.mkdir(parents=True, exist_ok=True)
        for icon_rel, icon_bytes in sorted(staged_icons.items()):
            (staging_root / icon_rel).write_bytes(icon_bytes)
    (staging_root / LOCK_FILENAME).write_bytes(lock_bytes)
    # Re-read and fully validate the staged tree before the target is touched.
    summary = validate_lock_tree(staging_root, "staging")
    expected_summary = [
        (plugin.plugin_id, plugin.version, plugin.script_sha256) for plugin in plugins
    ]
    if summary != expected_summary:
        raise SyncError("staging validation mismatch")
    return lock_bytes, staged_scripts, staged_icons


def read_previous_scripts(target_root: Path) -> set[str]:
    lock_path = target_root / LOCK_FILENAME
    if not lock_path.exists():
        return set()
    try:
        lock = parse_json_strict(lock_path.read_bytes(), str(lock_path))
        if not _is_plain_dict(lock) or type(lock.get("plugins")) is not list:
            raise SyncError("unsupported previous lock shape")
        scripts: set[str] = set()
        for entry in lock["plugins"]:
            if not _is_plain_dict(entry):
                continue
            script = entry.get("script")
            parts = previous_generated_script_parts(script)
            if parts is None:
                continue
            scripts.add(f"scripts/{parts[1]}")
        return scripts
    except (OSError, SyncError) as error:
        print(
            f"sync_builtin_plugins: warning: cannot inspect previous {LOCK_FILENAME} "
            f"for stale cleanup ({error})",
            file=sys.stderr,
        )
        return set()


def read_previous_icons(target_root: Path) -> set[str]:
    lock_path = target_root / LOCK_FILENAME
    if not lock_path.exists():
        return set()
    try:
        lock = parse_json_strict(lock_path.read_bytes(), str(lock_path))
        if not _is_plain_dict(lock) or type(lock.get("plugins")) is not list:
            raise SyncError("unsupported previous lock shape")
        icons: set[str] = set()
        for entry in lock["plugins"]:
            if not _is_plain_dict(entry):
                continue
            bundled_icon = entry.get("bundledIcon")
            if not _is_plain_dict(bundled_icon):
                continue
            for tone in ("light", "dark"):
                if tone not in bundled_icon:
                    continue
                rel = _previous_generated_icon_rel(bundled_icon[tone])
                if rel is not None:
                    icons.add(rel)
        return icons
    except (OSError, SyncError) as error:
        print(
            f"sync_builtin_plugins: warning: cannot inspect previous {LOCK_FILENAME} "
            f"for stale icon cleanup ({error})",
            file=sys.stderr,
        )
        return set()


def atomic_write(path: Path, data: bytes) -> None:
    if path.exists() and path.is_dir():
        raise SyncError(f"target path is a directory: {path}")
    parent = path.parent
    parent.mkdir(parents=True, exist_ok=True)
    fd, temp_name = tempfile.mkstemp(prefix=f".{path.name}.tmp-", dir=parent)
    temp_path = Path(temp_name)
    try:
        with os.fdopen(fd, "wb") as handle:
            handle.write(data)
            handle.flush()
            os.fsync(handle.fileno())
        os.chmod(temp_path, 0o644)
        os.replace(temp_path, path)
    except BaseException:
        try:
            temp_path.unlink()
        except OSError:
            pass
        raise


def check_target(
    target_root: Path,
    lock_bytes: bytes,
    staged_scripts: dict[str, bytes],
    staged_icons: dict[str, bytes],
) -> bool:
    up_to_date = True
    if target_root.is_symlink():
        print(f"out of date: target directory is a symbolic link: {display_path(target_root)}")
        return False
    lock_path = target_root / LOCK_FILENAME
    if not lock_path.is_file() or lock_path.is_symlink() or lock_path.read_bytes() != lock_bytes:
        print(f"out of date: {display_path(lock_path)}")
        up_to_date = False
    scripts_dir = target_root / "scripts"
    scripts_dir_unsafe = scripts_dir.is_symlink()
    if scripts_dir_unsafe:
        print(f"out of date: scripts directory is a symbolic link: {display_path(scripts_dir)}")
        up_to_date = False
    previous_scripts = read_previous_scripts(target_root)
    desired_rels = {LOCK_FILENAME, *staged_scripts.keys()}
    for script_rel, expected_bytes in staged_scripts.items():
        path = target_root.joinpath(*PurePosixPath(script_rel).parts)
        if scripts_dir_unsafe or (
            path.is_symlink()
            or not path.is_file()
            or path.read_bytes() != expected_bytes
        ):
            print(f"out of date: {display_path(path)}")
            up_to_date = False
    if not scripts_dir_unsafe:
        for stale_rel in sorted(previous_scripts - desired_rels):
            path = target_root.joinpath(*PurePosixPath(stale_rel).parts)
            if path.is_file() or path.is_symlink():
                print(f"stale generated file: {display_path(path)}")
                up_to_date = False
    icons_dir = target_root / "icons"
    icons_dir_unsafe = icons_dir.is_symlink()
    if icons_dir_unsafe:
        print(f"out of date: icons directory is a symbolic link: {display_path(icons_dir)}")
        up_to_date = False
    previous_icons = read_previous_icons(target_root)
    desired_icons = set(staged_icons.keys())
    for icon_rel, expected_bytes in staged_icons.items():
        path = target_root.joinpath(*PurePosixPath(icon_rel).parts)
        if icons_dir_unsafe or (
            path.is_symlink()
            or not path.is_file()
            or path.read_bytes() != expected_bytes
        ):
            print(f"out of date: {display_path(path)}")
            up_to_date = False
    if not icons_dir_unsafe:
        for stale_rel in sorted(previous_icons - desired_icons):
            path = target_root.joinpath(*PurePosixPath(stale_rel).parts)
            if path.is_file() or path.is_symlink():
                print(f"stale generated file: {display_path(path)}")
                up_to_date = False
    return up_to_date


def apply_target(
    target_root: Path,
    lock_bytes: bytes,
    staged_scripts: dict[str, bytes],
    staged_icons: dict[str, bytes],
) -> list[str]:
    if target_root.is_symlink():
        raise SyncError(f"target directory must not be a symbolic link: {target_root}")
    if target_root.exists() and not target_root.is_dir():
        raise SyncError(f"target path is not a directory: {target_root}")
    target_root.mkdir(parents=True, exist_ok=True)
    scripts_dir = target_root / "scripts"
    if scripts_dir.is_symlink():
        raise SyncError(f"target scripts directory must not be a symbolic link: {scripts_dir}")
    if scripts_dir.exists() and not scripts_dir.is_dir():
        raise SyncError(f"target scripts path is not a directory: {scripts_dir}")
    scripts_dir.mkdir(parents=True, exist_ok=True)
    icons_dir = target_root / "icons"
    if icons_dir.is_symlink():
        raise SyncError(f"target icons directory must not be a symbolic link: {icons_dir}")
    if icons_dir.exists() and not icons_dir.is_dir():
        raise SyncError(f"target icons path is not a directory: {icons_dir}")
    if staged_icons or icons_dir.exists():
        icons_dir.mkdir(parents=True, exist_ok=True)

    lock_path = target_root / LOCK_FILENAME
    if lock_path.is_symlink():
        raise SyncError(f"target lock must not be a symbolic link: {lock_path}")
    previous_scripts = read_previous_scripts(target_root)
    previous_icons = read_previous_icons(target_root)
    for script_rel, data in sorted(staged_scripts.items()):
        target_path = target_root.joinpath(*PurePosixPath(script_rel).parts)
        if target_path.is_symlink():
            raise SyncError(f"target script file must not be a symbolic link: {target_path}")
        if target_path.is_file() and target_path.read_bytes() == data:
            continue
        atomic_write(target_path, data)
    for icon_rel, data in sorted(staged_icons.items()):
        target_path = target_root.joinpath(*PurePosixPath(icon_rel).parts)
        if target_path.is_symlink():
            raise SyncError(f"target icon file must not be a symbolic link: {target_path}")
        if target_path.is_file() and target_path.read_bytes() == data:
            continue
        atomic_write(target_path, data)

    if not lock_path.is_file() or lock_path.read_bytes() != lock_bytes:
        atomic_write(lock_path, lock_bytes)

    # The new lock is committed; remove only exact generated files that the
    # previous lock referenced, strictly within real scripts/ and icons/ directories.
    removed: list[str] = []
    stale_script_rels = sorted(previous_scripts - set(staged_scripts.keys()))
    if stale_script_rels:
        if scripts_dir.is_symlink():
            print(
                "sync_builtin_plugins: warning: leaving stale scripts untouched because "
                f"scripts directory is a symbolic link: {display_path(scripts_dir)}",
                file=sys.stderr,
            )
        else:
            for stale_rel in stale_script_rels:
                parts = previous_generated_script_parts(stale_rel)
                if parts is None:
                    continue
                stale_path = scripts_dir / parts[1]
                try:
                    file_stat = os.lstat(stale_path)
                except FileNotFoundError:
                    continue
                except OSError as error:
                    print(
                        f"sync_builtin_plugins: warning: cannot inspect stale script "
                        f"{display_path(stale_path)} ({error})",
                        file=sys.stderr,
                    )
                    continue
                if stat.S_ISLNK(file_stat.st_mode):
                    print(
                        "sync_builtin_plugins: warning: leaving symbolic link untouched: "
                        f"{display_path(stale_path)}",
                        file=sys.stderr,
                    )
                    continue
                if not stat.S_ISREG(file_stat.st_mode):
                    continue
                try:
                    stale_path.unlink()
                except OSError as error:
                    print(
                        f"sync_builtin_plugins: warning: cannot remove stale script "
                        f"{display_path(stale_path)} ({error})",
                        file=sys.stderr,
                    )
                    continue
                removed.append(stale_rel)
    stale_icon_rels = sorted(previous_icons - set(staged_icons.keys()))
    if stale_icon_rels:
        if icons_dir.is_symlink():
            print(
                "sync_builtin_plugins: warning: leaving stale icons untouched because "
                f"icons directory is a symbolic link: {display_path(icons_dir)}",
                file=sys.stderr,
            )
        else:
            for stale_rel in stale_icon_rels:
                rel = _previous_generated_icon_rel(stale_rel)
                if rel is None:
                    continue
                stale_path = icons_dir / PurePosixPath(rel).name
                try:
                    file_stat = os.lstat(stale_path)
                except FileNotFoundError:
                    continue
                except OSError as error:
                    print(
                        f"sync_builtin_plugins: warning: cannot inspect stale icon "
                        f"{display_path(stale_path)} ({error})",
                        file=sys.stderr,
                    )
                    continue
                if stat.S_ISLNK(file_stat.st_mode):
                    print(
                        "sync_builtin_plugins: warning: leaving symbolic link untouched: "
                        f"{display_path(stale_path)}",
                        file=sys.stderr,
                    )
                    continue
                if not stat.S_ISREG(file_stat.st_mode):
                    continue
                try:
                    stale_path.unlink()
                except OSError as error:
                    print(
                        f"sync_builtin_plugins: warning: cannot remove stale icon "
                        f"{display_path(stale_path)} ({error})",
                        file=sys.stderr,
                    )
                    continue
                removed.append(rel)
    return removed


def display_path(path: Path) -> str:
    try:
        return path.resolve().relative_to(ROOT).as_posix()
    except ValueError:
        return str(path)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--dist",
        type=Path,
        default=DEFAULT_DIST,
        help=f"local plugin build dist directory (default: {DEFAULT_DIST})",
    )
    parser.add_argument(
        "--target",
        type=Path,
        default=DEFAULT_TARGET,
        help=f"Gradle assets/plugins target directory (default: {DEFAULT_TARGET})",
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="validate dist and report whether the target is already in sync",
    )
    args = parser.parse_args()

    dist_dir = args.dist.resolve()
    target_dir = Path(os.path.abspath(str(args.target)))
    plugins = load_dist_plugins(dist_dir)
    with tempfile.TemporaryDirectory(prefix="bibi-builtin-plugins-sync-") as temp:
        staging_root = Path(temp)
        lock_bytes, staged_scripts, staged_icons = stage_builtin_plugins(
            plugins, staging_root
        )
        if args.check:
            if check_target(target_dir, lock_bytes, staged_scripts, staged_icons):
                print(
                    f"Built-in plugin assets are up to date: {len(plugins)} plugin(s), "
                    f"{len(staged_scripts)} script(s), {len(staged_icons)} icon(s)"
                )
                return 0
            print("Built-in plugin assets are out of date; run the sync script without --check.")
            return 1
        removed = apply_target(target_dir, lock_bytes, staged_scripts, staged_icons)
        validate_lock_tree(target_dir, "target")
    print(
        f"Synced {len(plugins)} built-in plugin(s) from {display_path(dist_dir)} to "
        f"{display_path(target_dir)}"
    )
    for plugin in plugins:
        script_rel = builtin_script_rel(plugin.plugin_id)
        print(
            f"  {plugin.plugin_id} {plugin.version} "
            f"sha256={plugin.script_sha256} "
            f"-> {display_path(target_dir.joinpath(*PurePosixPath(script_rel).parts))}"
        )
    print(
        f"Lock: {display_path(target_dir / LOCK_FILENAME)} ({len(plugins)} plugin(s), "
        f"{len(staged_scripts)} script(s), {len(staged_icons)} icon(s))"
    )
    if removed:
        print(f"Removed {len(removed)} stale generated file(s): {', '.join(removed)}")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except SyncError as error:
        print(f"sync_builtin_plugins: {error}", file=sys.stderr)
        raise SystemExit(1)
