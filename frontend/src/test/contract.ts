// ---
// title: frontend/src/test/contract.ts
// description: 'contracts/openapi/settlebook-v1.openapi.json으로 프론트엔드 테스트의 요청·응답·픽스처를 필드 단위로 검사하는 계약 검사기'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] 프론트엔드 테스트가 손으로 만든 모의 응답을 쓰면 실제 백엔드와 필드 이름·타입·형식이 어긋나도 통과한다. 백엔드
//   OpenApiContractSnapshotTest가 필드 단위로 고정하는 같은 계약 파일을 읽어, 모의 응답과 화면이 보내는 요청을 검사해야
//   "계약만 공유하면 프론트엔드 단독으로 테스트 가능"이 성립한다.
// [동작] 입력: 메서드·경로·쿼리·본문·상태 코드 또는 스키마 이름+값 → 처리: 계약을 읽어 Ajv(JSON Schema 2020-12)로 컴파일한다.
//   응답(response 모드)은 계약에 선언된 모든 필드가 있어야 하고 선언 안 된 필드는 거부하며 값은 null을 허용한다(백엔드 Jackson이
//   모든 필드를 null 포함으로 직렬화하고 계약에 nullable 표시가 없기 때문). 요청(request 모드)은 계약의 required만 강제하고 선언
//   안 된 필드를 거부한다. int32·int64·float·double·uuid·date·date-time·email 형식과 minimum·maximum·enum·minLength를 검사한다.
//   경로 템플릿({voucherId})과 쿼리 파라미터 선언·형식도 확인한다. 4xx·5xx는 계약에 문서화되지 않았으므로 RFC 9457 문제 상세
//   모양({detail: string})일 때만 허용한다. → 출력: 위반 문자열 목록(비어 있으면 통과).
// [확인] src/test/contract.test.ts(검사기 자체), src/test/builders.contract.test.ts(픽스처), e2e/support/mock-backend.ts(모든
//   Playwright 요청·응답)에서 쓰며 일부러 필드를 바꾼 값이 거부되는 것을 확인했다.
// [한계] 계약에 required·nullable 정보가 거의 없어 "응답 필드는 전부 존재, 값은 null 가능"으로 해석한다. 외부 시뮬레이터(/sim)는
//   이 계약 범위 밖이다. 계약 파일 위치는 실행 디렉터리(frontend) 기준 ../contracts이며 CONTRACT_PATH로 바꿀 수 있다.

import { readFileSync } from "node:fs";
import path from "node:path";
import Ajv2020 from "ajv/dist/2020";
import type { ErrorObject, ValidateFunction } from "ajv/dist/2020";
import addFormats from "ajv-formats";

type JsonObject = Record<string, unknown>;

interface ContractParameter {
  in: string;
  name: string;
  required?: boolean;
  schema?: JsonObject;
}

interface ContractOperation {
  operationId?: string;
  parameters?: ContractParameter[];
  requestBody?: { content?: Record<string, { schema?: JsonObject }> };
  responses: Record<string, { content?: Record<string, { schema?: JsonObject }> }>;
}

interface ContractDocument {
  paths: Record<string, Record<string, ContractOperation>>;
  components: { schemas: Record<string, JsonObject> };
}

export interface MatchedOperation {
  method: string;
  template: string;
  operation: ContractOperation;
  pathParams: Record<string, string>;
}

export type SchemaMode = "response" | "request";

const CONTRACT_ID = "settlebook-contract";
const REF_PREFIX = "#/components/schemas/";

export const CONTRACT_PATH =
  process.env.CONTRACT_PATH ?? path.resolve(process.cwd(), "..", "contracts", "openapi", "settlebook-v1.openapi.json");

let cached: { doc: ContractDocument; ajv: Record<SchemaMode, Ajv2020> } | null = null;

function isObject(value: unknown): value is JsonObject {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** 계약 스키마를 모드별 엄격 스키마로 바꾼다(선언 안 된 필드 거부, 응답은 모든 필드 필수·null 허용). */
function tighten(node: unknown, mode: SchemaMode, refBase: string): unknown {
  if (Array.isArray(node)) return node.map((item) => tighten(item, mode, refBase));
  if (!isObject(node)) return node;
  const out: JsonObject = {};
  for (const [key, value] of Object.entries(node)) {
    if (key === "$ref" && typeof value === "string" && value.startsWith(REF_PREFIX)) {
      out.$ref = `${refBase}${value}`;
    } else if (key === "properties" && isObject(value)) {
      out.properties = Object.fromEntries(
        Object.entries(value).map(([name, schema]) => {
          const strict = tighten(schema, mode, refBase);
          return [name, mode === "response" ? { anyOf: [strict, { type: "null" }] } : strict];
        })
      );
    } else {
      out[key] = tighten(value, mode, refBase);
    }
  }
  if (isObject(node.properties)) {
    out.additionalProperties ??= false;
    if (mode === "response") out.required = Object.keys(node.properties);
  }
  return out;
}

function buildAjv(doc: ContractDocument, mode: SchemaMode): Ajv2020 {
  const ajv = new Ajv2020({ allErrors: true, strict: false, validateFormats: true });
  addFormats(ajv, ["uuid", "date", "date-time", "email"]);
  ajv.addFormat("int32", { type: "number", validate: (n: number) => Number.isInteger(n) && n >= -(2 ** 31) && n < 2 ** 31 });
  ajv.addFormat("int64", { type: "number", validate: (n: number) => Number.isSafeInteger(n) });
  ajv.addFormat("float", { type: "number", validate: (n: number) => Number.isFinite(n) });
  ajv.addFormat("double", { type: "number", validate: (n: number) => Number.isFinite(n) });
  ajv.addSchema({ $id: CONTRACT_ID, components: { schemas: tighten(doc.components.schemas, mode, "") } });
  return ajv;
}

function contract(): { doc: ContractDocument; ajv: Record<SchemaMode, Ajv2020> } {
  if (!cached) {
    const doc = JSON.parse(readFileSync(CONTRACT_PATH, "utf-8")) as ContractDocument;
    cached = { doc, ajv: { response: buildAjv(doc, "response"), request: buildAjv(doc, "request") } };
  }
  return cached;
}

const compiledByKey = new Map<string, ValidateFunction>();

function compile(schema: JsonObject, mode: SchemaMode, key: string): ValidateFunction {
  const cacheKey = `${mode}:${key}`;
  let validate = compiledByKey.get(cacheKey);
  if (!validate) {
    validate = contract().ajv[mode].compile(tighten(schema, mode, CONTRACT_ID) as JsonObject);
    compiledByKey.set(cacheKey, validate);
  }
  return validate;
}

function describe(errors: ErrorObject[] | null | undefined, label: string): string[] {
  return (errors ?? [])
    .filter((e) => e.keyword !== "anyOf")
    .filter((e) => !(e.keyword === "type" && e.params.type === "null"))
    .map((e) => {
      const where = `${label}${e.instancePath || ""}`;
      if (e.keyword === "additionalProperties") return `${where}: 계약에 없는 필드 "${String(e.params.additionalProperty)}"`;
      if (e.keyword === "required") return `${where}: 계약 필드 "${String(e.params.missingProperty)}" 누락`;
      return `${where}: ${e.message ?? e.keyword}`;
    });
}

export function contractSchemaNames(): string[] {
  return Object.keys(contract().doc.components.schemas).sort();
}

export function checkSchema(name: string, value: unknown, mode: SchemaMode = "response"): string[] {
  if (!(name in contract().doc.components.schemas)) return [`스키마 ${name}이(가) 계약에 없음`];
  const validate = compile({ $ref: `${REF_PREFIX}${name}` }, mode, `schema:${name}`);
  return validate(value) ? [] : describe(validate.errors, name);
}

export function findOperation(method: string, pathname: string): MatchedOperation | null {
  const lower = method.toLowerCase();
  for (const [template, operations] of Object.entries(contract().doc.paths)) {
    const operation = operations[lower];
    if (!operation) continue;
    const names: string[] = [];
    const pattern = new RegExp(
      `^${template.replace(/[.*+?^$()|[\]\\]/g, "\\$&").replace(/\{([^}]+)\}/g, (_, name: string) => {
        names.push(name);
        return "([^/]+)";
      })}$`
    );
    const match = pattern.exec(pathname);
    if (match) {
      const pathParams = Object.fromEntries(names.map((name, i) => [name, decodeURIComponent(match[i + 1] ?? "")]));
      return { method: lower, template, operation, pathParams };
    }
  }
  return null;
}

function coerceParameter(raw: string, schema: JsonObject | undefined): unknown {
  if (schema?.type === "integer" || schema?.type === "number") return /^-?\d+(\.\d+)?$/.test(raw) ? Number(raw) : raw;
  if (schema?.type === "boolean") return raw === "true" ? true : raw === "false" ? false : raw;
  return raw;
}

function checkParameters(matched: MatchedOperation, query: Record<string, string>): string[] {
  const label = `${matched.method.toUpperCase()} ${matched.template}`;
  const declared = matched.operation.parameters ?? [];
  const violations: string[] = [];
  const values: Record<string, Record<string, string>> = { query, path: matched.pathParams };
  for (const name of Object.keys(query)) {
    if (!declared.some((p) => p.in === "query" && p.name === name)) violations.push(`${label}: 계약에 없는 쿼리 파라미터 "${name}"`);
  }
  for (const param of declared) {
    const raw = values[param.in]?.[param.name];
    if (raw === undefined) {
      if (param.required && (param.in === "query" || param.in === "path")) violations.push(`${label}: 필수 ${param.in} 파라미터 "${param.name}" 누락`);
      continue;
    }
    if (!param.schema) continue;
    const validate = compile(param.schema, "request", `param:${matched.template}:${param.in}:${param.name}`);
    if (!validate(coerceParameter(raw, param.schema))) {
      violations.push(...describe(validate.errors, `${label} ${param.in}.${param.name}="${raw}"`));
    }
  }
  return violations;
}

function bodySchema(content: Record<string, { schema?: JsonObject }> | undefined): JsonObject | undefined {
  if (!content) return undefined;
  return (content["application/json"] ?? content["*/*"] ?? Object.values(content)[0])?.schema;
}

/** 화면이 보낸 요청(경로·쿼리·본문)이 계약과 맞는지 검사한다. */
export function checkRequest(method: string, pathname: string, query: Record<string, string>, body: unknown): string[] {
  const matched = findOperation(method, pathname);
  if (!matched) return [`${method.toUpperCase()} ${pathname}: 계약에 없는 API`];
  const violations = checkParameters(matched, query);
  const schema = bodySchema(matched.operation.requestBody?.content);
  const label = `${method.toUpperCase()} ${matched.template} 요청 본문`;
  if (schema) {
    const validate = compile(schema, "request", `request:${matched.method}:${matched.template}`);
    if (!validate(body)) violations.push(...describe(validate.errors, label));
  } else if (body !== null && body !== undefined) {
    violations.push(`${label}: 계약에 요청 본문이 없는데 본문을 보냄`);
  }
  return violations;
}

function isProblemDetail(body: unknown): boolean {
  return isObject(body) && typeof body.detail === "string";
}

/** 모의 서버가 돌려줄 응답(상태·본문)이 계약과 맞는지 검사한다. */
export function checkResponse(method: string, pathname: string, status: number, body: unknown): string[] {
  const matched = findOperation(method, pathname);
  if (!matched) return [`${method.toUpperCase()} ${pathname}: 계약에 없는 API`];
  const label = `${method.toUpperCase()} ${matched.template} ${String(status)} 응답`;
  if (status >= 400) {
    return isProblemDetail(body) ? [] : [`${label}: 오류 응답은 RFC 9457 문제 상세({detail: string}) 모양이어야 함`];
  }
  const declared = matched.operation.responses[String(status)];
  if (!declared) {
    return [`${label}: 계약에 없는 상태 코드 (계약: ${Object.keys(matched.operation.responses).join(", ")})`];
  }
  const schema = bodySchema(declared.content);
  if (!schema) return body === undefined || body === null ? [] : [`${label}: 계약에 응답 본문이 없는데 본문을 보냄`];
  const validate = compile(schema, "response", `response:${matched.method}:${matched.template}:${String(status)}`);
  return validate(body) ? [] : describe(validate.errors, label);
}
