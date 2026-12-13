// Carrito (lógica pura). El total que muestra es una estimación: el definitivo lo calcula el CRUD con su catálogo.
export const MAX_LINEAS = 20;
export const MAX_CANTIDAD = 100;

const acotar = (n) => Math.min(MAX_CANTIDAD, Math.max(1, Math.trunc(Number(n)) || 1));

export function agregar(lineas, producto) {
  const existente = lineas.find((l) => l.productoId === producto.id);
  if (existente) return cambiarCantidad(lineas, producto.id, existente.cantidad + 1);
  if (lineas.length >= MAX_LINEAS) return lineas;
  return [...lineas, { productoId: producto.id, nombre: producto.nombre, precioClp: producto.precioClp, cantidad: 1 }];
}

export const cambiarCantidad = (lineas, productoId, cantidad) =>
  lineas.map((l) => (l.productoId === productoId ? { ...l, cantidad: acotar(cantidad) } : l));

export const quitar = (lineas, productoId) => lineas.filter((l) => l.productoId !== productoId);

export const total = (lineas) => lineas.reduce((suma, l) => suma + l.precioClp * l.cantidad, 0);

export const aPedido = (lineas, tiendaId, medioPago) => ({
  tiendaId,
  medioPago,
  items: lineas.map(({ productoId, cantidad }) => ({ productoId, cantidad })),
});

export function nuevaClave() {
  if (globalThis.crypto.randomUUID) return globalThis.crypto.randomUUID();
  return Array.from(globalThis.crypto.getRandomValues(new Uint8Array(16)), (b) => b.toString(16).padStart(2, '0')).join('');
}

/** Misma compra, misma Idempotency-Key (reintentos tras 503 o sin respuesta); si el carrito cambia, clave nueva. */
export function intentoPara(anterior, pedido, generar = nuevaClave) {
  const firma = JSON.stringify(pedido);
  return anterior?.firma === firma ? anterior : { firma, clave: generar() };
}
