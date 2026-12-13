export default function Paginado({ pagina, tamano, total, cambiar }) {
  const paginas = Math.max(1, Math.ceil(total / tamano));
  return (
    <div className="fila">
      <button className="secundario" disabled={pagina === 0} onClick={() => cambiar(pagina - 1)}>Anterior</button>
      <span>Página {pagina + 1} de {paginas} · {total} {total === 1 ? 'venta' : 'ventas'}</span>
      <button className="secundario" disabled={pagina + 1 >= paginas} onClick={() => cambiar(pagina + 1)}>Siguiente</button>
    </div>
  );
}
