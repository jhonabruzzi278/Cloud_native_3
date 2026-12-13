export default function Estado({ estado, texto, motivo }) {
  return (
    <>
      <span className={`estado estado-${estado}`}>{estado}</span> <span>{texto}</span>
      {motivo && <div className="motivo">{motivo}</div>}
    </>
  );
}
