/** Lee el payload de un JWT para MOSTRARLO. No verifica la firma: eso lo hacen API Gateway y el BFF. */
export function decodificarClaims(token) {
  const base64 = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
  const binario = atob(base64.padEnd(Math.ceil(base64.length / 4) * 4, '='));
  return JSON.parse(new TextDecoder().decode(Uint8Array.from(binario, (c) => c.charCodeAt(0))));
}
