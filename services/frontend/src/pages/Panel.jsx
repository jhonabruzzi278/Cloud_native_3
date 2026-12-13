import { useState } from 'react';
import { fecha, pesos } from '../format.js';
import { useCarga } from '../useCarga.js';
import Paginado from './Paginado.jsx';

const SIN_FILTROS = { tienda: '', desde: '', hasta: '' };

export default function Panel({ api }) {
  const [filtros, setFiltros] = useState(SIN_FILTROS);
  const [pagina, setPagina] = useState(0);
  const tiendas = useCarga(() => api.catalogo().then((c) => c.tiendas), [api]);
  const panel = useCarga(() => api.panel({ ...filtros, pagina }), [api, filtros, pagina]);

  const filtrar = (campo) => (e) => {
    setFiltros((actual) => ({ ...actual, [campo]: e.target.value }));
    setPagina(0);
  };

  return (
    <section>
      <h2>Ventas procesadas</h2>
      <p className="nota">Solo ventas confirmadas (PROCESSED), sin datos del cliente. Las pendientes o rechazadas no aparecen aquí.</p>
      <div className="fila">
        <label>Tienda
          <select value={filtros.tienda} onChange={filtrar('tienda')}>
            <option value="">Todas</option>
            {tiendas.datos?.map((t) => <option key={t.id} value={t.nombre}>{t.nombre}</option>)}
          </select>
        </label>
        <label>Desde <input type="date" value={filtros.desde} onChange={filtrar('desde')} /></label>
        <label>Hasta <input type="date" value={filtros.hasta} onChange={filtrar('hasta')} /></label>
        <button className="secundario" onClick={() => { setFiltros(SIN_FILTROS); setPagina(0); }}>Limpiar</button>
        <button onClick={panel.recargar}>Actualizar</button>
      </div>
      {panel.cargando && !panel.datos && <p>Cargando…</p>}
      {panel.error && <p className="error" role="alert">{panel.error} <button onClick={panel.recargar}>Reintentar</button></p>}
      {panel.datos?.ventas.length === 0 && <p>No hay ventas procesadas con esos filtros.</p>}
      {panel.datos?.ventas.length > 0 && (
        <>
          <table>
            <thead><tr><th>Procesada</th><th>Tienda</th><th>Canal</th><th>Categoría</th><th>Producto</th><th>Cant.</th><th>Total</th></tr></thead>
            <tbody>
              {panel.datos.ventas.map((v) => (
                <tr key={v.eventId}>
                  <td>{fecha(v.procesadaEn)}{v.tardia && ' (tardía)'}</td>
                  <td>{v.tienda}</td>
                  <td>{v.canal}</td>
                  <td>{v.categoria}</td>
                  <td>{v.producto}</td>
                  <td>{v.cantidad}</td>
                  <td>{pesos(v.totalClp)}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <Paginado {...panel.datos} cambiar={setPagina} />
        </>
      )}
    </section>
  );
}
