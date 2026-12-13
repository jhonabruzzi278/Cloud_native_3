import { describe, expect, it, vi } from 'vitest';
import { consultaPanel, crearApi } from '../src/api.js';

const json = (status, cuerpo) => ({ status, ok: status >= 200 && status < 300, json: async () => cuerpo });
const authFalsa = () => ({ getToken: vi.fn(async ({ forzar } = {}) => (forzar ? 'T2' : 'T1')), reautenticar: vi.fn() });

describe('cliente de la API', () => {
  it('manda el access token como Bearer y la Idempotency-Key en el checkout', async () => {
    const fetchFn = vi.fn(async () => json(202, { ordenId: '1' }));
    const api = crearApi({ apiBase: 'http://api', auth: authFalsa(), fetchFn });
    await api.checkout({ items: [] }, 'clave-123456');
    const [url, opciones] = fetchFn.mock.calls[0];
    expect(url).toBe('http://api/bff/checkout');
    expect(opciones.headers).toMatchObject({ Authorization: 'Bearer T1', 'Idempotency-Key': 'clave-123456' });
  });

  it('ante un 401 renueva el token una vez; si sigue, reautentica', async () => {
    const auth = authFalsa();
    const fetchFn = vi.fn(async () => json(401, {}));
    const api = crearApi({ apiBase: 'http://api', auth, fetchFn });
    await expect(api.catalogo()).rejects.toMatchObject({ status: 401 });
    expect(fetchFn).toHaveBeenCalledTimes(2);
    expect(fetchFn.mock.calls[1][1].headers.Authorization).toBe('Bearer T2');
    expect(auth.reautenticar).toHaveBeenCalledTimes(1);
  });

  it('muestra el detalle problem+json y no reintenta un 503', async () => {
    const fetchFn = vi.fn(async () => json(503, { detail: 'Servicio no disponible' }));
    const api = crearApi({ apiBase: 'http://api', auth: authFalsa(), fetchFn });
    await expect(api.checkout({}, 'clave-123456')).rejects.toMatchObject({ status: 503, message: 'Servicio no disponible' });
    expect(fetchFn).toHaveBeenCalledTimes(1);
  });

  it('sin sesión no llama a la API', async () => {
    const fetchFn = vi.fn();
    const api = crearApi({ apiBase: 'http://api', auth: { getToken: async () => null }, fetchFn });
    await expect(api.catalogo()).rejects.toMatchObject({ status: 401 });
    expect(fetchFn).not.toHaveBeenCalled();
  });
});

describe('FE-04: consulta del panel', () => {
  it('no tiene parámetro de estado y omite filtros vacíos', () => {
    expect(consultaPanel()).toBe('pagina=0&tamano=20');
  });

  it('incluye el día "hasta" completo', () => {
    const q = new URLSearchParams(consultaPanel({ tienda: 'Paris Online', desde: '2026-12-01', hasta: '2026-12-01' }));
    expect(q.get('tienda')).toBe('Paris Online');
    expect(new Date(q.get('hasta')) - new Date(q.get('desde'))).toBe(24 * 3600 * 1000);
    expect(q.has('status')).toBe(false);
  });
});
