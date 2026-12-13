import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MAX_LINEAS, aPedido, agregar, cambiarCantidad, intentoPara, nuevaClave, quitar, total } from '../src/cart.js';
import { seguirOrden } from '../src/seguimiento.js';

const polera = { id: 1, nombre: 'Polera', precioClp: 5990 };
const jeans = { id: 2, nombre: 'Jeans', precioClp: 14990 };

describe('FE-03: carrito', () => {
  it('suma, acota cantidades y quita líneas', () => {
    let lineas = agregar(agregar(agregar([], polera), polera), jeans);
    expect(total(lineas)).toBe(2 * 5990 + 14990);
    lineas = cambiarCantidad(lineas, 1, 500);
    expect(lineas[0].cantidad).toBe(100);
    expect(cambiarCantidad(lineas, 1, '')[0].cantidad).toBe(1);
    expect(quitar(lineas, 1)).toHaveLength(1);
  });

  it('respeta el máximo de líneas del contrato', () => {
    let lineas = [];
    for (let id = 1; id <= MAX_LINEAS + 5; id++) lineas = agregar(lineas, { id, nombre: 'p', precioClp: 1 });
    expect(lineas).toHaveLength(MAX_LINEAS);
  });

  it('el pedido no lleva precios ni identidad', () => {
    expect(aPedido(agregar([], polera), 'paris-online', 'débito')).toEqual({
      tiendaId: 'paris-online', medioPago: 'débito', items: [{ productoId: 1, cantidad: 1 }],
    });
  });

  it('reintentar la misma compra reutiliza la Idempotency-Key; cambiarla genera otra', () => {
    const pedido = aPedido(agregar([], polera), 't', 'débito');
    const primero = intentoPara(null, pedido);
    expect(intentoPara(primero, pedido).clave).toBe(primero.clave);
    expect(intentoPara(primero, { ...pedido, medioPago: 'efectivo' }).clave).not.toBe(primero.clave);
    expect(nuevaClave()).toMatch(/^[A-Za-z0-9._:-]{8,100}$/);
  });
});

describe('seguimiento de la orden', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('consulta cada 3 s hasta que deja de estar PENDING', async () => {
    const api = { orden: vi.fn().mockResolvedValueOnce({ estado: 'PENDING' }).mockResolvedValue({ estado: 'PROCESSED' }) };
    const alActualizar = vi.fn();
    seguirOrden({ api, ordenId: 'x', alActualizar, alFallar: vi.fn() });
    await vi.advanceTimersByTimeAsync(2999);
    expect(api.orden).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(10_000);
    expect(api.orden).toHaveBeenCalledTimes(2);
    expect(alActualizar).toHaveBeenLastCalledWith({ estado: 'PROCESSED' });
  });

  it('sigue tras un fallo pasajero y se detiene al salir de la pantalla', async () => {
    const api = { orden: vi.fn().mockRejectedValue(Object.assign(new Error('503'), { status: 503 })) };
    const detener = seguirOrden({ api, ordenId: 'x', alActualizar: vi.fn(), alFallar: vi.fn() });
    await vi.advanceTimersByTimeAsync(6000);
    expect(api.orden).toHaveBeenCalledTimes(2);
    detener();
    await vi.advanceTimersByTimeAsync(9000);
    expect(api.orden).toHaveBeenCalledTimes(2);
  });
});
