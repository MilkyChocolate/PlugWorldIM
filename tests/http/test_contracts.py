"""Fast contract/resource checks; these do not certify a running server."""
import hashlib
import json
from pathlib import Path
import unittest
from jsonschema import Draft202012Validator
from contract_support import ROOT, document, resolve, validate_response


class ContractResources(unittest.TestCase):
    def test_self_contained_schemas_and_operations(self):
        expected = {'friends': 2, 'groups': 3}
        for name, count in expected.items():
            doc = document(name)
            self.assertEqual('3.1.0', doc['openapi'])
            self.assertEqual('/', doc['servers'][0]['url'])
            methods = [op for item in doc['paths'].values() for method, op in item.items()
                       if method in ('get', 'put', 'post')]
            self.assertEqual(count, len(methods))
            self.assertEqual(count, len({op['operationId'] for op in methods}))
            for schema in doc['components']['schemas'].values():
                Draft202012Validator.check_schema(resolve(schema, doc))

    def test_schema_checker_rejects_bad_actual_response(self):
        doc = document('groups')
        good = {'requestId': '10000000-0000-4000-8000-000000000001',
                'error': {'code': 'VALIDATION_FAILED', 'message': 'Invalid request.'}}
        validate_response(doc, '/v1/groups', 'POST', 400, good)
        for bad in ({}, {**good, 'requestId': 'not-a-uuid'}, {**good, 'extra': True}):
            with self.assertRaises(Exception):
                validate_response(doc, '/v1/groups', 'POST', 400, bad)
        with self.assertRaises(AssertionError):
            validate_response(doc, '/v1/groups', 'POST', 400,
                              {**good, 'error': {'code': 'FAKE_SUCCESS', 'message': 'bad'}})

    def test_pinned_resources_and_licenses(self):
        folder = ROOT / 'docs/swagger'
        lock = json.loads((folder / 'vendor-lock.json').read_text(encoding='utf-8'))
        self.assertEqual('5.36.0', lock['version'])
        self.assertEqual(set(lock['files']), set(lock['sha256_lf']))
        for name, digest in lock['sha256_lf'].items():
            raw = (folder / 'public/vendor' / name).read_bytes().replace(b'\r\n', b'\n')
            self.assertEqual(digest, hashlib.sha256(raw).hexdigest(), name)
        self.assertIn('Apache License', (folder / 'public/vendor/LICENSE').read_text())
        self.assertIn('Copyright', (folder / 'public/vendor/NOTICE').read_text())

    def test_only_local_page_assets(self):
        folder = ROOT / 'docs/swagger/public'
        html = (folder / 'index.html').read_text(encoding='utf-8')
        self.assertNotIn('https://', html)
        self.assertIn('/openapi/friends.openapi.json', html)
        self.assertIn('/openapi/groups.openapi.json', html)
        js = (folder / 'app.js').read_text(encoding='utf-8')
        self.assertIn('validatorUrl: null', js)
        self.assertIn('persistAuthorization: false', js)
        self.assertIn('queryConfigEnabled: false', js)


if __name__ == '__main__':
    result = unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(ContractResources))
    raise SystemExit(0 if result.wasSuccessful() and result.testsRun == 4 and not result.skipped else 1)
