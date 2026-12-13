const clp = new Intl.NumberFormat('es-CL', { style: 'currency', currency: 'CLP', maximumFractionDigits: 0 });
const fechaHora = new Intl.DateTimeFormat('es-CL', { dateStyle: 'short', timeStyle: 'medium' });

export const pesos = (n) => clp.format(n ?? 0);
export const fecha = (iso) => (iso ? fechaHora.format(new Date(iso)) : '—');
