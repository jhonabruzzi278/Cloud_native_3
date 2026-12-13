import { useCallback, useEffect, useState } from 'react';

/** Cargando / error / datos, con botón de reintento. Ignora respuestas de una carga ya reemplazada. */
export function useCarga(cargar, dependencias) {
  const [estado, setEstado] = useState({ cargando: true, error: '', datos: null });
  const [vuelta, setVuelta] = useState(0);
  useEffect(() => {
    let vigente = true;
    setEstado((previo) => ({ ...previo, cargando: true, error: '' }));
    cargar()
      .then((datos) => vigente && setEstado({ cargando: false, error: '', datos }))
      .catch((e) => vigente && setEstado({ cargando: false, error: e.message, datos: null }));
    return () => { vigente = false; };
  }, [...dependencias, vuelta]);
  return { ...estado, recargar: useCallback(() => setVuelta((v) => v + 1), []) };
}
