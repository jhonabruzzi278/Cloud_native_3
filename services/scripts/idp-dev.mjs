// Proveedor de tokens de DESARROLLO para probar la SPA sin tenant de Entra ID. Nunca se despliega.
//   node services/scripts/idp-dev.mjs
// Genera una clave RSA en memoria (la privada no se escribe a disco), publica el JWKS en services/.dev-idp/ (lo sirve
// el contenedor idp-dev y lo lee el BFF) y firma access tokens con la forma de Entra v2 en http://127.0.0.1:8095/token.
import { createSign, generateKeyPairSync, randomUUID } from 'node:crypto';
import { mkdirSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const ISSUER = 'http://idp-dev/dev/v2.0';
const API = process.env.ENTRA_API_CLIENT_ID || '11111111-1111-1111-1111-111111111111';
const SPA = '22222222-2222-2222-2222-222222222222';
const ORIGEN = process.env.SPA_ORIGIN || 'http://localhost:5173';
const PUERTO = Number(process.env.IDP_PORT || 8095);
const USUARIOS = {
  a: { name: 'Cliente A (desarrollo)', oid: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa' },
  b: { name: 'Cliente B (desarrollo)', oid: 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb' },
};

const { publicKey, privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const kid = `dev-${randomUUID().slice(0, 8)}`;
const carpeta = join(dirname(fileURLToPath(import.meta.url)), '..', '.dev-idp');
mkdirSync(carpeta, { recursive: true });
writeFileSync(join(carpeta, 'jwks.json'), JSON.stringify({ keys: [{ ...publicKey.export({ format: 'jwk' }), use: 'sig', alg: 'RS256', kid }] }));

const b64 = (objeto) => Buffer.from(JSON.stringify(objeto)).toString('base64url');
function firmar(usuario) {
  const ahora = Math.floor(Date.now() / 1000);
  const cuerpo = `${b64({ alg: 'RS256', typ: 'JWT', kid })}.${b64({
    iss: ISSUER, aud: API, azp: SPA, ver: '2.0', scp: 'ventas.crear ventas.leer',
    ...USUARIOS[usuario], iat: ahora, nbf: ahora - 30, exp: ahora + 3600,
  })}`;
  return `${cuerpo}.${createSign('RSA-SHA256').update(cuerpo).sign(privateKey, 'base64url')}`;
}

createServer((peticion, respuesta) => {
  const cabeceras = { 'Access-Control-Allow-Origin': ORIGEN, 'Access-Control-Allow-Headers': 'Content-Type', 'Content-Type': 'application/json' };
  const responder = (estado, cuerpo) => respuesta.writeHead(estado, cabeceras).end(cuerpo ? JSON.stringify(cuerpo) : undefined);
  if (peticion.method === 'OPTIONS') return responder(204);
  if (peticion.method !== 'POST' || peticion.url !== '/token') return responder(404, { error: 'solo POST /token' });
  let datos = '';
  peticion.on('data', (parte) => { datos += parte; });
  peticion.on('end', () => {
    let usuario;
    try { usuario = JSON.parse(datos).usuario; } catch { return responder(400, { error: 'JSON inválido' }); }
    if (!Object.hasOwn(USUARIOS, usuario)) return responder(400, { error: 'usuario debe ser a o b' });
    return responder(200, { accessToken: firmar(usuario) });
  });
}).listen(PUERTO, '127.0.0.1', () => console.log(`idp de desarrollo en http://127.0.0.1:${PUERTO}/token · kid=${kid} · aud=${API}`));
