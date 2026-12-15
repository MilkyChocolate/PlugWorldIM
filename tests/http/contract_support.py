"""Validate actual responses against the self-contained OpenAPI 3.1 response schemas."""
import json
from pathlib import Path
from jsonschema import Draft202012Validator, FormatChecker

ROOT = Path(__file__).resolve().parents[2]


def document(name):
    return json.loads((ROOT / 'contracts/http' / (name + '.openapi.json')).read_text(encoding='utf-8'))


def resolve(value, doc):
    if isinstance(value, dict):
        if '$ref' in value:
            reference = value['$ref']
            if not reference.startswith('#/'):
                raise ValueError('Only self-contained local references are allowed')
            target = doc
            for part in reference[2:].split('/'):
                target = target[part.replace('~1', '/').replace('~0', '~')]
            return {**resolve(target, doc), **resolve({k: v for k, v in value.items() if k != '$ref'}, doc)}
        return {key: resolve(child, doc) for key, child in value.items()}
    if isinstance(value, list):
        return [resolve(child, doc) for child in value]
    return value


def validate_response(doc, path, method, status, body):
    response = resolve(doc['paths'][path][method.lower()]['responses'][str(status)], doc)
    content = response.get('content', {}).get('application/json')
    if content:
        Draft202012Validator(content['schema'], format_checker=FormatChecker()).validate(body)
    codes = response.get('x-error-codes')
    if codes and body['error']['code'] not in codes:
        raise AssertionError('Response error code is not declared in OpenAPI')
