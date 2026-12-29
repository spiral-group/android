#!/usr/bin/env python3
# Copyright 2026 the Spiral authors.
#
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Generates the Kotlin client of the Spiral platform API. Python 3 standard library only.

    generate.py --refresh <openapi.json> --commit <sha>   import the backend's export, then generate
    generate.py                                           generate from the committed spec.json
    generate.py --check                                   fail if the committed sources differ

The backend writes its export with `cargo test --test openapi_export`
(`target/openapi/openapi.json`). `spec.json` is that export without the admin
operations, what WITHDRAWN_TAGS and WITHDRAWN_FIELDS name, and what only they
use.

Written by hand, and checked here against the spec so that they cannot drift:
the schemas in HAND_WRITTEN and the problem types (`AgentPlatformProblemType`).
"""

import argparse
import copy
import json
import re
import shutil
import sys
import textwrap
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
SPEC = HERE / "spec.json"
MODULE = ROOT / "libraries/agentplatform"
PACKAGE = "io.element.android.libraries.agentplatform.api"
TEST_PACKAGE = "io.element.android.libraries.agentplatform.test"
API_DIR = MODULE / "api/src/generated/kotlin" / PACKAGE.replace(".", "/")
TEST_DIR = MODULE / "test/src/generated/kotlin" / TEST_PACKAGE.replace(".", "/")
PROBLEM_TYPES = MODULE / "api/src/main/kotlin" / PACKAGE.replace(".", "/") / "AgentPlatformProblemType.kt"

METHODS = ("get", "post", "put", "patch", "delete")

# The interface name of a tag, where the tag's own words are not it.
TAG_NAMES = {"operator-voice-sessions": "VoiceSessions"}

# Answers handed over as bytes: the GDPR documents, which the person receives
# exactly as the server wrote them, the event stream, the room tools' reads,
# which the SDK's rules read (spiral-platform::tools, RoomToolsRules), and the
# voice catalog, which Rust reads too (spiral-platform::call::language).
RAW_OPERATIONS = {"export_me", "export_handler", "get_sync", "get_room_tools", "get_tools_catalog", "get_voice_languages"}

# Operations that also get a twin named `…Raw`: the request's JSON body as given, and the answer's as the server wrote it, whatever its
# status (a failure's is `AgentPlatformError.Http.body`). What Rust's Agent Center writes and reads (spiral-platform::call::agent_center),
# what its phone lookup reads (spiral-platform::phone_lookup), and the turn-off whose answer its store of the chat's call translation reads
# (spiral-platform::tools::call_translation).
# Read whole, not streamed, so a read whose connection was lost goes once more, as any other.
RAW_TWINS = {
    "attach_handler",
    "delete_tool",
    "end_or_purge_handler",
    "fetch_agent_usage",
    "fetch_session_handler",
    "get_phone",
    "get_session_controls",
    "join_check_handler",
    "list_for_owner_handler",
    "lookup_contacts",
    "put_session_control",
}

# The owner's decisions: bounded in time.
ONE_SHOT_OPERATIONS = {"decide_handler"}

# Takes no token. Any other operation without `security` is taken for a mistake in the spec.
UNAUTHENTICATED_OPERATIONS = {"join_waitlist"}

# Sent on every request by the client itself.
IMPLICIT_HEADERS = {"accept-language"}

# What the server dropped after the commit of the committed export, or is about to: every operation of a tag, and fields of a schema.
# `--refresh` leaves them out. An export that has none of an entry is refused, so an entry goes when the server's change arrives.
WITHDRAWN_TAGS = set()
WITHDRAWN_FIELDS = {}

# Problem types only an admin operation answers.
ADMIN_PROBLEMS = {"report-already-handled"}

# The shape each hand-written serializer was written against. Unions as
# `tag value -> {property: required}` under the name of the tag.
HAND_WRITTEN = {
    "ApprovalStateResponse": {
        "tag": "status",
        "variants": {"pending": {}, "approved": {}, "rejected": {}, "edited": {"new_body": True}, "expired": {}},
    },
    "DecideRequest": {"tag": "action", "variants": {"approve": {}, "reject": {}, "edit": {"new_body": True}}},
    "DeliveryResponse": {
        "tag": "kind",
        "variants": {
            "not_sent": {},
            "sent": {"event_id": True},
            "send_failed": {"reason": True},
            "deferred": {"deferred_kind": True},
            "applied": {},
        },
    },
    "EnqueueItemOutcome": {"tag": "status", "variants": {"queued": {"id": True}, "duplicate": {}, "invalid": {"reason": True}}},
    "EnqueueResponseItem": {"allOf": ["EnqueueItemOutcome"], "properties": {"target_mxid": True}},
    # Google's two fields are read leniently: a server without Sign in with Google leaves them out (google-sign-in § 7).
    "SignInMethodsResponse": {
        "properties": {"apple": True, "apple_available": True, "google": True, "google_available": True, "phrase": True}
    },
    "ProblemDetails": {
        "properties": {
            "detail": True,
            "existing_session_id": False,
            "handled": False,
            "instance": False,
            "max_batch": False,
            "pause_until": False,
            "reason": False,
            "recording_agent": False,
            "recording_owner": False,
            "remaining": False,
            "resets_at": False,
            "room_kind": False,
            "rules_version": False,
            "status": True,
            "title": True,
            "type": True,
        }
    },
}

KOTLIN_KEYWORDS = {
    "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null",
    "object", "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while",
}

HEADER = """/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

// AUTOGENERATED by tools/spiral/openapi/generate.py - DO NOT EDIT MANUALLY.
"""


def fail(message):
    sys.exit(f"generate.py: {message}")


# --- Names ---------------------------------------------------------------


def words(name):
    return [w for w in re.split(r"[^A-Za-z0-9]+", name) if w]


def pascal(name):
    return "".join(w.capitalize() if w.isupper() else w[0].upper() + w[1:] for w in words(name))


def camel(name):
    result = pascal(name)
    result = result[0].lower() + result[1:]
    return f"`{result}`" if result in KOTLIN_KEYWORDS else result


def constant(value):
    result = "_".join(words(value)).upper()
    if not re.fullmatch("[A-Z][A-Z0-9_]*", result):
        fail(f"no constant name for {value!r}")
    return result


def literal(text):
    """A Kotlin string literal."""
    if any(ord(c) < 32 for c in text):
        fail(f"a control character in {text!r}")
    return '"' + re.sub(r'(["$\\])', r"\\\1", text) + '"'


def tag_name(tag):
    return TAG_NAMES.get(tag) or pascal(tag)


def operation_name(operation_id):
    return camel(re.sub(r"_handler$", "", operation_id))


def ref_name(ref):
    return ref.rsplit("/", 1)[-1]


# --- Spec ----------------------------------------------------------------


def refs(node):
    if isinstance(node, dict):
        if isinstance(node.get("$ref"), str):
            yield ref_name(node["$ref"])
        for value in node.values():
            yield from refs(value)
    elif isinstance(node, list):
        for value in node:
            yield from refs(value)


def closure(nodes, schemas):
    seen, todo = set(), list(refs(nodes))
    while todo:
        name = todo.pop()
        if name in seen:
            continue
        seen.add(name)
        todo += refs(schemas[name])
    return seen


def is_admin(path, operation):
    return path.startswith("/api/v1/admin/") or "admin" in operation.get("tags", [])


def leave_out_withdrawn(spec):
    """Takes WITHDRAWN_TAGS and WITHDRAWN_FIELDS out of the spec; how many operations went."""
    left_out, tags = 0, set()
    for path in list(spec["paths"]):
        item = spec["paths"][path]
        for method in [m for m in METHODS if m in item and WITHDRAWN_TAGS & set(item[m].get("tags", []))]:
            tags |= set(item[method]["tags"])
            left_out += 1
            del item[method]
        if not any(method in item for method in METHODS):
            del spec["paths"][path]
    gone = sorted(WITHDRAWN_TAGS - tags)
    for name, fields in WITHDRAWN_FIELDS.items():
        schema = spec["components"]["schemas"].get(name, {})
        for field in sorted(fields):
            if schema.get("properties", {}).pop(field, None) is None:
                gone.append(f"{name}.{field}")
            schema["required"] = [f for f in schema.get("required", []) if f != field]
    if gone:
        fail(f"the server dropped {gone}: take them out of WITHDRAWN_TAGS and WITHDRAWN_FIELDS")
    return left_out


def filter_spec(export, commit):
    """The export without the admin operations, what the server withdraws, and the schemas and tags only they use."""
    spec = copy.deepcopy(export)
    withdrawn = leave_out_withdrawn(spec)
    admin, total = 0, withdrawn
    for path in list(spec["paths"]):
        item = spec["paths"][path]
        for method in METHODS:
            if method in item:
                total += 1
                if is_admin(path, item[method]):
                    admin += 1
                    del item[method]
        if not any(method in item for method in METHODS):
            del spec["paths"][path]
    schemas = spec["components"]["schemas"]
    # The event stream's payloads go too: the Rust SDK reads that stream (AD7), the spec names them only in prose.
    used = closure(spec["paths"], schemas)
    spec["components"]["schemas"] = {name: schemas[name] for name in sorted(used)}
    tags = {tag for item in spec["paths"].values() for m in METHODS if m in item for tag in item[m].get("tags", [])}
    spec["tags"] = [tag for tag in spec.get("tags", []) if tag["name"] in tags]
    spec["paths"] = dict(sorted(spec["paths"].items()))
    spec["x-spiral-source"] = {"commit": commit, "operations": total, "admin_operations_left_out": admin, "withdrawn_operations_left_out": withdrawn}
    return spec


def union_shape(schema):
    """`(tag, {tag value: {property: required}})` of a `oneOf` whose variants carry a one-value string enum."""
    variants, tags = {}, set()
    for variant in schema["oneOf"]:
        constants = {
            name: prop.get("const", (prop.get("enum") or [None])[0])
            for name, prop in variant.get("properties", {}).items()
            if "const" in prop or len(prop.get("enum", [])) == 1
        }
        if len(constants) != 1:
            return None
        tag, value = next(iter(constants.items()))
        tags.add(tag)
        required = variant.get("required", [])
        variants[value] = {name: name in required for name in sorted(variant["properties"]) if name != tag}
    return (tags.pop(), variants) if len(tags) == 1 else None


def hand_written_shape(schema, schemas):
    if "oneOf" in schema:
        resolved = {"oneOf": [schemas[ref_name(v["$ref"])] if "$ref" in v else v for v in schema["oneOf"]]}
        shape = union_shape(resolved)
        if shape is None:
            return None
        tag, variants = shape
        return {"tag": tag, "variants": variants}
    if "allOf" in schema:
        parents, properties = [], {}
        for part in schema["allOf"]:
            if "$ref" in part:
                parents.append(ref_name(part["$ref"]))
            for name in part.get("properties", {}):
                properties[name] = name in part.get("required", [])
        return {"allOf": parents, "properties": properties}
    required = schema.get("required", [])
    return {"properties": {name: name in required for name in sorted(schema.get("properties", {}))}}


def check_hand_written(schemas):
    for name, expected in HAND_WRITTEN.items():
        if name not in schemas:
            fail(f"{name} is written by hand but is no longer in the spec")
        actual = hand_written_shape(schemas[name], schemas)
        if actual != expected:
            fail(f"{name} changed in the spec; update its Kotlin by hand and HAND_WRITTEN.\n  was {expected}\n  now {actual}")


def hand_written_variants(spec):
    """The named variants of the hand-written unions: their Kotlin is the union's, so they get none of their own."""
    schemas = spec["components"]["schemas"]
    unions = [name for name in HAND_WRITTEN if "oneOf" in schemas[name]]
    variants = {ref_name(v["$ref"]) for name in unions for v in schemas[name]["oneOf"] if "$ref" in v}
    elsewhere = set(refs([spec["paths"]] + [schema for name, schema in schemas.items() if name not in unions]))
    if variants & elsewhere:
        fail(f"variants of a hand-written union used on their own: {sorted(variants & elsewhere)}; write them by hand too")
    return variants


def check_raw_twins(spec):
    known = {item[method]["operationId"] for item in spec["paths"].values() for method in METHODS if method in item}
    if RAW_TWINS - known:
        fail(f"RAW_TWINS not in the spec: {sorted(RAW_TWINS - known)}")


def check_problem_types(spec):
    known = set(re.findall(r'"/errors/([a-z0-9-]+)"', PROBLEM_TYPES.read_text()))
    mentioned = set(re.findall(r"/errors/([a-z0-9]+(?:-[a-z0-9]+)*)", json.dumps(spec))) - ADMIN_PROBLEMS
    missing = sorted(mentioned - known)
    if missing:
        fail(f"problem types in the spec but not in {PROBLEM_TYPES.name}: {missing}")


# --- Types ---------------------------------------------------------------


class Type:
    """A Kotlin type, the imports it needs and whether the spec lets it be null."""

    def __init__(self, kotlin, imports=(), nullable=False):
        self.kotlin, self.imports, self.nullable = kotlin, set(imports), nullable


def kotlin_type(schema, where):
    if "$ref" in schema:
        name = ref_name(schema["$ref"])
        return Type(name, [model_import(name)])
    if "oneOf" in schema or "anyOf" in schema:
        options = schema.get("oneOf") or schema.get("anyOf")
        others = [o for o in options if o.get("type") != "null"]
        if len(others) == 1 and len(options) == 2:
            inner = kotlin_type(others[0], where)
            return Type(inner.kotlin, inner.imports, nullable=True)
        fail(f"{where}: an inline union; give it a name in the backend")
    if "allOf" in schema:
        parts = schema["allOf"]
        if len(parts) == 1:
            return kotlin_type(parts[0], where)
        fail(f"{where}: an inline allOf")
    kind, nullable = schema.get("type"), False
    if isinstance(kind, list):
        nullable = "null" in kind
        rest = [k for k in kind if k != "null"]
        if len(rest) != 1:
            fail(f"{where}: type {kind}")
        kind = rest[0]
    fmt = schema.get("format")
    if kind == "string":
        if "enum" in schema:
            fail(f"{where}: an inline enum; give it a name in the backend")
        # A date alone has no type of its own below the minimum SDK; it stays text.
        result = Type("Instant", ["kotlin.time.Instant"]) if fmt == "date-time" else Type("String")
    elif kind == "boolean":
        result = Type("Boolean")
    elif kind == "integer":
        result = Type("Int") if fmt in ("int32", "uint32") else Type("Long")
    elif kind == "number":
        result = Type("Double")
    elif kind == "array":
        item = kotlin_type(schema["items"], where + "[]")
        result = Type(f"List<{item.kotlin}{'?' if item.nullable else ''}>", item.imports)
    elif kind == "object" or kind is None:
        extra = schema.get("additionalProperties")
        if schema.get("properties"):
            fail(f"{where}: an inline object; give it a name in the backend")
        if isinstance(extra, dict) and extra:
            value = kotlin_type(extra, where + "{}")
            result = Type(f"Map<String, {value.kotlin}{'?' if value.nullable else ''}>", value.imports)
        else:
            # Free-form JSON, whatever it holds: `serde_json::Value` is typed as an object in the export.
            result = Type("JsonElement", ["kotlinx.serialization.json.JsonElement"])
    else:
        fail(f"{where}: type {kind}")
    result.nullable = nullable
    return result


def model_import(name):
    return f"{PACKAGE}.model.{name}"


# --- Text ----------------------------------------------------------------


def doc_lines(text):
    """The spec's prose as KDoc lines. Kotlin nests comments, so `/*` is escaped too."""
    text = text.replace("*/", "*&#47;").replace("/*", "/&#42;")
    out = []
    for paragraph in re.split(r"\n\s*\n", text.strip()):
        block = []
        for line in paragraph.split("\n"):
            # A list item starts a line of its own.
            if re.match(r"\s*([-*]|\d+\.)\s", line) and block:
                out += textwrap.wrap(" ".join(block), 140, break_long_words=False, break_on_hyphens=False)
                block = []
            block.append(line.strip())
        out += textwrap.wrap(" ".join(block), 140, break_long_words=False, break_on_hyphens=False)
        out.append("")
    return [line.rstrip() for line in out[:-1]]


def kdoc(lines, indent=""):
    while lines and not lines[0]:
        lines = lines[1:]
    if not lines:
        return []
    return [f"{indent}/**"] + [f"{indent} * {line}".rstrip() for line in lines] + [f"{indent} */"]


def source(package, imports, body):
    imports = sorted(i for i in imports if i.rsplit(".", 1)[0] != package)
    text = HEADER + f"\npackage {package}\n\n"
    if imports:
        text += "".join(f"import {i}\n" for i in imports) + "\n"
    return text + "\n".join(body).rstrip() + "\n"


# --- Models --------------------------------------------------------------


def generate_model(name, schema):
    package = f"{PACKAGE}.model"
    imports = {"kotlinx.serialization.Serializable"}
    body = kdoc(doc_lines(schema.get("description", "")))
    if "enum" in schema:
        if schema.get("type") != "string":
            fail(f"{name}: an enum that is not text")
        # Open on purpose: a value this build does not know is kept, not refused.
        body += ["@Serializable", "@JvmInline", f"value class {name}(val value: String) {{", "    /** Whether this build knows the value. */"]
        body += ["    val isKnown: Boolean get() = this in entries", "", "    companion object {"]
        for value in schema["enum"]:
            body.append(f"        val {constant(value)} = {name}({literal(value)})")
        body += ["", "        /** Every value this build knows. */", f"        val entries: List<{name}> = listOf({', '.join(constant(v) for v in schema['enum'])})"]
        body += ["    }", "}"]
        return source(package, imports, body)
    if schema.get("type") != "object" or "oneOf" in schema or "allOf" in schema:
        fail(f"{name}: neither an object nor an enum; write it by hand (HAND_WRITTEN)")
    properties = schema.get("properties", {})
    if not properties:
        fail(f"{name}: an object without properties")
    required = set(schema.get("required", []))
    fields = []
    for key in sorted(properties, key=lambda k: (k not in required, k)):
        prop = properties[key]
        kind = kotlin_type(prop, f"{name}.{key}")
        imports |= kind.imports
        # A required field that may be null has no default: a server that leaves it out fails the decode.
        optional = key not in required
        if optional and name.endswith("State"):
            fail(f"{name}.{key}: Konsist allows no defaults in a class named …State")
        fields += kdoc(doc_lines(prop.get("description", "")), "    ")
        wire = camel(key)
        if wire.strip("`") != key:
            imports.add("kotlinx.serialization.SerialName")
            fields.append(f"    @SerialName({literal(key)})")
        null = "?" if optional or kind.nullable else ""
        fields.append(f"    val {wire}: {kind.kotlin}{null}{' = null' if optional else ''},")
    body += ["@Serializable", f"data class {name}("] + fields + [")"]
    return source(package, imports, body)


# --- Operations ----------------------------------------------------------


def response_type(operation, where):
    """`(type, imports, nullable, raw)` of what a success answers."""
    if operation["operationId"] in RAW_OPERATIONS:
        return "ResponseBody", {"okhttp3.ResponseBody"}, False, True
    kinds, empty = [], False
    for status, response in operation["responses"].items():
        if not status.startswith("2"):
            continue
        content = response.get("content", {})
        if not content:
            empty = True
            continue
        if list(content) != ["application/json"]:
            fail(f"{where}: answers {list(content)}; add it to RAW_OPERATIONS")
        kinds.append(kotlin_type(content["application/json"]["schema"], where))
    names = {k.kotlin for k in kinds}
    if len(names) > 1:
        fail(f"{where}: successes of different types {names}")
    if not kinds:
        return "Unit", set(), False, False
    return kinds[0].kotlin, kinds[0].imports, empty, False


def operation_model(path, method, operation):
    where = operation["operationId"]
    params = []
    for parameter in operation.get("parameters", []):
        name, place = parameter["name"], parameter["in"]
        if place == "header" and name.lower() in IMPLICIT_HEADERS:
            continue
        kind = kotlin_type(parameter["schema"], f"{where}({name})")
        if place == "path":
            annotation = "Path"
        elif place == "query":
            annotation = "Query"
        elif place == "header":
            annotation = "Header"
        else:
            fail(f"{where}: a {place} parameter")
        optional = not parameter.get("required", False) or kind.nullable
        if place == "path" and optional:
            fail(f"{where}: the path parameter {name} may be null")
        params.append(
            {
                "wire": name,
                "name": camel(name),
                "type": kind.kotlin + ("?" if optional else ""),
                "optional": optional,
                "imports": kind.imports,
                "annotation": f"@{annotation}({literal(name)})",
                "annotation_import": f"retrofit2.http.{annotation}",
                "doc": parameter.get("description", ""),
            }
        )
    body = operation.get("requestBody")
    if body:
        content = body["content"]
        if list(content) != ["application/json"] or not body.get("required"):
            fail(f"{where}: a body that is optional or not JSON")
        kind = kotlin_type(content["application/json"]["schema"], f"{where}(body)")
        params.append(
            {
                "wire": "body",
                "name": "body",
                "type": kind.kotlin,
                "optional": False,
                "imports": kind.imports,
                "annotation": "@Body",
                "annotation_import": "retrofit2.http.Body",
                "doc": "",
            }
        )
    order = {"@Path": 0, "@Body": 1, "@Quer": 2, "@Head": 3}
    params.sort(key=lambda p: (p["optional"], order[p["annotation"][:5]]))
    kind, imports, nullable, raw = response_type(operation, where)
    authenticated = bool(operation.get("security"))
    if authenticated == (where in UNAUTHENTICATED_OPERATIONS):
        fail(f"{where}: {'takes a token now' if authenticated else 'has no security'}; see UNAUTHENTICATED_OPERATIONS")
    name = operation_name(operation["operationId"])
    return {
        "name": name,
        "log_name": f"{camel(tag_name(operation['tags'][0]))}.{name}".replace("`", ""),
        "path": path,
        "method": method.upper(),
        "params": params,
        "type": kind + ("?" if nullable else ""),
        "imports": set(imports),
        "nullable": nullable,
        "streamed": raw,
        "one_shot": where in ONE_SHOT_OPERATIONS,
        "authenticated": authenticated,
        "summary": operation.get("summary", ""),
        "description": operation.get("description", ""),
    }


def raw_twin(op):
    """The twin of an operation in RAW_TWINS. Its answer may lack a body, so that a success without one keeps its status."""
    if op["streamed"]:
        fail(f"{op['name']}: answers raw already; not one for RAW_TWINS")
    body = {"type": "RequestBody", "imports": {"okhttp3.RequestBody"}}
    return op | {
        "name": f"{op['name']}Raw",
        "params": [p | body if p["wire"] == "body" else p for p in op["params"]],
        "type": "ResponseBody?",
        "imports": {"okhttp3.ResponseBody"},
        "nullable": True,
        "summary": f"[{op['name']}] with its bodies as they are on the wire.",
        "description": "",
    }


def generate_api(tag, operations):
    name = f"{tag_name(tag)}Api"
    imports = {f"{PACKAGE}.AgentPlatformResult"}
    body = kdoc(doc_lines(f"The platform's `{tag}` operations.")) + [f"interface {name} {{"]
    for index, op in enumerate(operations):
        if index:
            body.append("")
        imports |= op["imports"] | {f"retrofit2.http.{op['method']}"}
        doc = doc_lines(op["summary"])
        if op["description"] and op["description"] != op["summary"]:
            doc += [""] + doc_lines(op["description"])
        documented = [p for p in op["params"] if p["doc"]]
        if documented:
            doc.append("")
            for p in documented:
                doc += doc_lines(f"@param {p['name'].strip('`')} {p['doc']}")
        body += kdoc(doc, "    ")
        imports.add(f"{PACKAGE}.Operation")
        body.append(f"    @Operation({literal(op['log_name'])})")
        if not op["authenticated"]:
            imports.add(f"{PACKAGE}.Unauthenticated")
            body.append("    @Unauthenticated")
        if op["one_shot"]:
            imports.add(f"{PACKAGE}.OneShot")
            body.append("    @OneShot")
        if op["nullable"]:
            imports.add(f"{PACKAGE}.NullableBody")
            body.append("    @NullableBody")
        if op["streamed"]:
            imports.add("retrofit2.http.Streaming")
            body.append("    @Streaming")
        body.append(f"    @{op['method']}({literal(op['path'].lstrip('/'))})")
        result = f"AgentPlatformResult<{op['type']}>"
        if not op["params"]:
            body.append(f"    suspend fun {op['name']}(): {result}")
            continue
        body.append(f"    suspend fun {op['name']}(")
        for p in op["params"]:
            imports |= p["imports"] | {p["annotation_import"]}
            body.append(f"        {p['annotation']} {p['name']}: {p['type']}{' = null' if p['optional'] else ''},")
        body.append(f"    ): {result}")
    body.append("}")
    return source(f"{PACKAGE}.rest", imports, body)


def generate_client(tags):
    body = kdoc(
        [
            "The Spiral platform API for one signed-in account, one interface per tag of the spec.",
            "",
            "Nothing here throws for what the server or the network does: every call answers an [AgentPlatformResult].",
        ]
    )
    body.append("interface AgentPlatformClient {")
    body += [f"    val {camel(tag_name(tag))}: {tag_name(tag)}Api" for tag in tags] + ["}"]
    return source(PACKAGE, {f"{PACKAGE}.rest.{tag_name(tag)}Api" for tag in tags}, body)


def generate_fake_api(tag, operations):
    api = f"{tag_name(tag)}Api"
    utils = "io.element.android.tests.testutils"
    imports = {f"{PACKAGE}.rest.{api}", f"{PACKAGE}.AgentPlatformResult", f"{utils}.lambda.lambdaError", f"{utils}.simulateLongTask"}
    body = [f"class Fake{api}("]
    for op in operations:
        imports |= op["imports"]
        for p in op["params"]:
            imports |= p["imports"]
        signature = ", ".join(p["type"] for p in op["params"])
        ignored = ", ".join("_" for _ in op["params"]) + " -> " if len(op["params"]) > 1 else ""
        body.append(f"    private val {op['name']}Result: ({signature}) -> AgentPlatformResult<{op['type']}> = {{ {ignored}lambdaError() }},")
    body.append(f") : {api} {{")
    for index, op in enumerate(operations):
        if index:
            body.append("")
        args = ", ".join(p["name"] for p in op["params"])
        result = f"AgentPlatformResult<{op['type']}>"
        if op["params"]:
            body.append(f"    override suspend fun {op['name']}(")
            body += [f"        {p['name']}: {p['type']}," for p in op["params"]]
            body.append(f"    ): {result} = simulateLongTask {{")
        else:
            body.append(f"    override suspend fun {op['name']}(): {result} = simulateLongTask {{")
        body += [f"        {op['name']}Result({args})", "    }"]
    body.append("}")
    return source(f"{TEST_PACKAGE}.rest", imports, body)


def generate_fake_client(tags):
    imports = {f"{PACKAGE}.AgentPlatformClient"}
    body = ["class FakeAgentPlatformClient("]
    for tag in tags:
        api = f"{tag_name(tag)}Api"
        imports |= {f"{PACKAGE}.rest.{api}", f"{TEST_PACKAGE}.rest.Fake{api}"}
        body.append(f"    override val {camel(tag_name(tag))}: {api} = Fake{api}(),")
    body.append(") : AgentPlatformClient")
    return source(TEST_PACKAGE, imports, body)


def generate(spec):
    """`{path: text}` of every generated file."""
    schemas = spec["components"]["schemas"]
    check_hand_written(schemas)
    check_problem_types(spec)
    check_raw_twins(spec)
    by_tag = {}
    for path, item in spec["paths"].items():
        for method in METHODS:
            if method in item:
                operation = item[method]
                if len(operation.get("tags", [])) != 1:
                    fail(f"{operation['operationId']}: one tag expected, has {operation.get('tags')}")
                model = operation_model(path, method, operation)
                has_twin = operation["operationId"] in RAW_TWINS
                by_tag.setdefault(operation["tags"][0], []).extend([model, raw_twin(model)] if has_twin else [model])
    tags = sorted(by_tag, key=tag_name)
    files, used = {}, set()
    for tag in tags:
        names = [op["name"] for op in by_tag[tag]]
        if len(names) != len(set(names)):
            fail(f"{tag}: two operations of one name in {names}")
        files[API_DIR / "rest" / f"{tag_name(tag)}Api.kt"] = generate_api(tag, by_tag[tag])
        files[TEST_DIR / "rest" / f"Fake{tag_name(tag)}Api.kt"] = generate_fake_api(tag, by_tag[tag])
        for op in by_tag[tag]:
            for imports in [op["imports"]] + [p["imports"] for p in op["params"]]:
                used |= {i.rsplit(".", 1)[1] for i in imports if i.startswith(f"{PACKAGE}.model.")}
    files[API_DIR / "AgentPlatformClient.kt"] = generate_client(tags)
    files[TEST_DIR / "FakeAgentPlatformClient.kt"] = generate_fake_client(tags)
    parts = hand_written_variants(spec)
    for name in sorted(used | closure([schemas[n] for n in used], schemas)):
        if name not in HAND_WRITTEN and name not in parts:
            files[API_DIR / "model" / f"{name}.kt"] = generate_model(name, schemas[name])
    return files


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--refresh", metavar="OPENAPI_JSON", help="the backend's export to import into spec.json first")
    parser.add_argument("--commit", help="the backend commit the export was made from (with --refresh)")
    parser.add_argument("--check", action="store_true", help="write nothing; fail if a generated file differs")
    args = parser.parse_args()
    if args.refresh:
        if not args.commit or args.check:
            parser.error("--refresh needs --commit, and does not go with --check")
        spec = filter_spec(json.loads(Path(args.refresh).read_text()), args.commit)
        SPEC.write_text(json.dumps(spec, indent=1, ensure_ascii=False) + "\n")
    spec = json.loads(SPEC.read_text())
    files = generate(spec)
    operations = sum(method in item for item in spec["paths"].values() for method in METHODS)
    print(f"{operations} operations, {sum(1 for f in files if f.parent.name == 'model')} models")
    if args.check:
        existing = {p for d in (API_DIR, TEST_DIR) for p in d.rglob("*.kt")}
        stale = sorted(str(p.relative_to(ROOT)) for p in existing ^ set(files))
        stale += sorted(str(p.relative_to(ROOT)) for p in existing & set(files) if p.read_text() != files[p])
        if stale:
            fail("out of date, run generate.py:\n  " + "\n  ".join(stale))
        return
    for directory in (API_DIR, TEST_DIR):
        shutil.rmtree(directory, ignore_errors=True)
    for path, text in files.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)


if __name__ == "__main__":
    main()
