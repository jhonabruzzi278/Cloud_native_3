// FE-06 y FE-07: el bundle no puede conocer hosts internos, rutas del CRUD ni (en producción) el modo de desarrollo.
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const PROHIBIDO = [
  [/\bkafka(-\d)?:\d+|:9092\b/i, 'broker de Kafka'],
  [/postgres(ql)?:\/\/|jdbc:|:5432\b/i, 'conexión a PostgreSQL'],
  [/\/\/(crud|bff|kafka|postgres)[\w-]*[:/]/i, 'host interno'],
  [/\/api\/(ordenes|ventas|productos)/, 'ruta directa al CRUD'],
  [/client_secret\s*[:=]\s*["'][^"']{8,}/i, 'secreto de cliente'],
];
if (process.env.VITE_DEV_AUTH !== 'true') PROHIBIDO.push([/idp-dev-local/, 'proveedor de tokens de desarrollo']);

const dist = fileURLToPath(new URL('../dist/', import.meta.url));
const archivos = readdirSync(dist, { recursive: true, withFileTypes: true })
  .filter((e) => e.isFile() && /\.(js|html|css)$/.test(e.name))
  .map((e) => join(e.parentPath, e.name));

const hallazgos = archivos.flatMap((archivo) => {
  const texto = readFileSync(archivo, 'utf8');
  return PROHIBIDO.filter(([patron]) => patron.test(texto)).map(([, que]) => `${archivo}: ${que}`);
});

if (archivos.length === 0 || hallazgos.length > 0) {
  console.error(hallazgos.join('\n') || 'dist/ está vacío');
  process.exit(1);
}
console.log(`bundle correcto: ${archivos.length} archivos revisados, sin hosts internos ni secretos`);
