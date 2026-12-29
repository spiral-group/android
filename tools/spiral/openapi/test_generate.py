# Copyright 2026 the Spiral authors.
#
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Tests of generate.py: what it refuses, and what it writes for text that Kotlin reads its own way."""

import copy
import json
import unittest
from unittest import mock

import generate


class GenerateTest(unittest.TestCase):
    def setUp(self):
        self.spec = json.loads(generate.SPEC.read_text())

    def generate(self):
        return generate.generate(self.spec)

    def operation(self, operation_id):
        for item in self.spec["paths"].values():
            for operation in item.values():
                if operation["operationId"] == operation_id:
                    return operation
        self.fail(operation_id)

    def assert_refused(self, words):
        with self.assertRaises(SystemExit) as raised:
            self.generate()
        self.assertIn(words, str(raised.exception))

    def test_every_operation_is_generated(self):
        count = sum(text.count("    suspend fun ") for path, text in self.generate().items() if path.parent.name == "rest" and "Fake" not in path.name)
        self.assertEqual(count, 94 + len(generate.RAW_TWINS))

    def test_a_raw_twin_takes_and_answers_bodies_as_they_are(self):
        text = next(t for p, t in self.generate().items() if p.name == "SessionControlsApi.kt")
        twin = text[text.index("suspend fun putSessionControlRaw(") :]
        self.assertIn("@Body body: RequestBody,\n    ): AgentPlatformResult<ResponseBody?>", twin)
        # Before it: neither streamed, which would cost a read its retry, nor failing on a success without a body
        annotations = text[: text.index("suspend fun putSessionControlRaw(")].rsplit("*/", 1)[1]
        self.assertIn("@NullableBody", annotations)
        self.assertNotIn("@Streaming", annotations)

    def test_a_raw_twin_of_an_operation_the_spec_lost_is_refused(self):
        self.operation("join_check_handler")["operationId"] = "join_check_two"
        self.assert_refused("RAW_TWINS not in the spec: ['join_check_handler']")

    def test_enum_values_are_escaped(self):
        self.spec["components"]["schemas"]["LeavePolicyJson"]["enum"] = ['a"b', "c$d", "e\\f"]
        text = next(t for p, t in self.generate().items() if p.name == "LeavePolicyJson.kt")
        for line in ('A_B = LeavePolicyJson("a\\"b")', 'C_D = LeavePolicyJson("c\\$d")', 'E_F = LeavePolicyJson("e\\\\f")'):
            self.assertIn(line, text)

    def test_an_enum_value_without_a_name_is_refused(self):
        self.spec["components"]["schemas"]["LeavePolicyJson"]["enum"] = ["1st"]
        self.assert_refused("no constant name")

    def test_a_nullable_path_parameter_is_refused(self):
        self.operation("fetch_approval")["parameters"][0]["schema"]["type"] = ["string", "null"]
        self.assert_refused("may be null")

    def test_an_optional_path_parameter_is_refused(self):
        self.operation("fetch_approval")["parameters"][0]["required"] = False
        self.assert_refused("may be null")

    def test_an_operation_without_security_is_refused(self):
        del self.operation("fetch_approval")["security"]
        self.assert_refused("fetch_approval: has no security")

    def test_an_operation_that_takes_a_token_again_is_refused(self):
        self.operation("join_waitlist")["security"] = [{"bearer_auth": []}]
        self.assert_refused("join_waitlist: takes a token now")

    def test_a_changed_union_is_refused(self):
        schemas = self.spec["components"]["schemas"]
        original = copy.deepcopy(schemas["DeliveryResponse"])
        schemas["DeliveryResponse"]["oneOf"].pop()
        self.assert_refused("DeliveryResponse changed")
        schemas["DeliveryResponse"] = original
        variant = generate.ref_name(schemas["DeliveryResponse"]["oneOf"][1]["$ref"])
        schemas[variant]["properties"]["at"] = {"type": "string"}
        self.assert_refused("DeliveryResponse changed")

    def test_the_variants_of_a_hand_written_union_get_no_kotlin_of_their_own(self):
        names = {path.stem for path in self.generate()}
        self.assertIn("DecideResponse", names)
        self.assertNotIn("DeliveryResponseSent", names)
        self.assertNotIn("ApprovalStateResponseEdited", names)

    def test_a_variant_used_on_its_own_is_refused(self):
        schemas = self.spec["components"]["schemas"]
        schemas["DecideResponse"]["properties"]["sent"] = {"$ref": "#/components/schemas/DeliveryResponseSent"}
        self.assert_refused("variants of a hand-written union used on their own: ['DeliveryResponseSent']")

    def test_a_discriminator_changes_nothing(self):
        before = self.generate()
        self.spec["components"]["schemas"]["DeliveryResponse"]["discriminator"] = {"propertyName": "kind"}
        self.assertEqual(before, self.generate())

    def with_withdrawn(self):
        """The committed spec as an export of a server that still has what is withdrawn, which nothing is in the committed one."""
        for name, value in {
            "WITHDRAWN_TAGS": {"verifications"},
            "WITHDRAWN_FIELDS": {"ContactErasureCountsBody": {"verifications"}, "NeedsActionSection": {"verifications"}},
        }.items():
            patch = mock.patch.object(generate, name, value)
            patch.start()
            self.addCleanup(patch.stop)
        export = copy.deepcopy(self.spec)
        operation = copy.deepcopy(self.operation("fetch_approval")) | {"operationId": "fetch_detail", "tags": ["verifications"]}
        operation["responses"]["200"]["content"]["application/json"]["schema"] = {"$ref": "#/components/schemas/VerificationApprovalResponse"}
        export["paths"]["/api/v1/verifications/{id}"] = {"get": operation}
        schemas = export["components"]["schemas"]
        schemas["VerificationApprovalResponse"] = {"type": "object", "required": ["id"], "properties": {"id": {"type": "string"}}}
        for name in ("ContactErasureCountsBody", "NeedsActionSection"):
            schemas[name]["properties"]["verifications"] = {"type": "array", "items": {"$ref": "#/components/schemas/VerificationApprovalResponse"}}
            schemas[name]["required"].append("verifications")
        return export

    def test_what_the_server_withdraws_is_left_out_of_an_export_that_has_it(self):
        spec = generate.filter_spec(self.with_withdrawn(), "abc")
        self.assertEqual(spec["paths"], self.spec["paths"])
        self.assertEqual(spec["components"], self.spec["components"])
        self.assertEqual(spec["x-spiral-source"]["withdrawn_operations_left_out"], 1)
        self.assertEqual(generate.generate(spec), self.generate())

    def test_an_export_without_what_is_withdrawn_asks_for_the_entry_to_go(self):
        export = self.with_withdrawn()
        del export["components"]["schemas"]["NeedsActionSection"]["properties"]["verifications"]
        with self.assertRaises(SystemExit) as raised:
            generate.filter_spec(export, "abc")
        self.assertIn("the server dropped ['NeedsActionSection.verifications']", str(raised.exception))

    def test_an_unknown_problem_type_is_refused(self):
        self.operation("fetch_approval")["description"] = "`409 /errors/moon-phase`"
        self.assert_refused("moon-phase")


if __name__ == "__main__":
    unittest.main()
