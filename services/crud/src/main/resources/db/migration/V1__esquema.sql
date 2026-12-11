-- Esquema del MS CRUD de ventas. Fuente de verdad del estado de cada venta (PENDING -> PROCESSED | REJECTED).
-- Contrato de eventos y transiciones: docs/contrato-eventos.md

CREATE TABLE tienda (
    id      text PRIMARY KEY,
    nombre  text    NOT NULL,
    formato text    NOT NULL CHECK (formato IN ('tienda', 'online')),
    ciudad  text    NOT NULL,
    activa  boolean NOT NULL DEFAULT true
);

-- precio_clp <= 20 000 000 y quantity <= 100 mantienen totalClp en 32 bits, que es lo que acepta ms-validador.
CREATE TABLE producto (
    id         bigint PRIMARY KEY,
    nombre     text    NOT NULL,
    categoria  text    NOT NULL,
    precio_clp integer NOT NULL CHECK (precio_clp BETWEEN 1 AND 20000000),
    activo     boolean NOT NULL DEFAULT true
);

-- Una orden = un checkout del carrito. Agrupa sus ventas solo aqui: en Kafka cada linea es una Sale v1 (D2).
CREATE TABLE orden (
    id              uuid PRIMARY KEY,
    customer_id     text        NOT NULL,
    tienda_id       text        NOT NULL REFERENCES tienda (id),
    channel         text        NOT NULL,
    payment_method  text        NOT NULL,
    idempotency_key text        NOT NULL,
    -- Huella del cuerpo: la misma Idempotency-Key con otro carrito es un error del cliente (422), no un reintento.
    request_hash    text        NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT orden_idempotencia UNIQUE (customer_id, idempotency_key)
);

CREATE TABLE venta (
    event_id       uuid PRIMARY KEY,
    orden_id       uuid        NOT NULL REFERENCES orden (id),
    linea          smallint    NOT NULL,
    customer_id    text        NOT NULL,
    event_time     timestamptz NOT NULL,
    store          text        NOT NULL,
    store_format   text        NOT NULL,
    city           text        NOT NULL,
    channel        text        NOT NULL,
    producto_id    bigint      NOT NULL REFERENCES producto (id),
    category       text        NOT NULL,
    product        text        NOT NULL,
    quantity       integer     NOT NULL CHECK (quantity BETWEEN 1 AND 100),
    unit_price_clp integer     NOT NULL CHECK (unit_price_clp > 0),
    total_clp      bigint      NOT NULL CHECK (total_clp > 0),
    payment_method text        NOT NULL,
    status         text        NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'PROCESSED', 'REJECTED')),
    reason         text,
    stage          text CHECK (stage IN ('VALIDACION', 'NEGOCIO', 'CRUD')),
    late           boolean,
    processed_at   timestamptz,
    created_at     timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT venta_linea_unica UNIQUE (orden_id, linea)
);

CREATE INDEX venta_cliente_idx ON venta (customer_id, created_at DESC);
-- El panel solo lee PROCESSED, ordenadas por processed_at.
CREATE INDEX venta_procesadas_idx ON venta (processed_at DESC) WHERE status = 'PROCESSED';
CREATE INDEX venta_pendientes_idx ON venta (created_at) WHERE status = 'PENDING';

-- Defensa en profundidad: PROCESSED y REJECTED son terminales aunque alguien haga un UPDATE a mano.
CREATE FUNCTION venta_estado_terminal() RETURNS trigger AS
$$
BEGIN
    IF OLD.status IN ('PROCESSED', 'REJECTED') AND NEW.status IS DISTINCT FROM OLD.status THEN
        RAISE EXCEPTION 'venta % en estado terminal %: no puede pasar a %', OLD.event_id, OLD.status, NEW.status
            USING ERRCODE = 'check_violation';
    END IF;
    NEW.updated_at := now();
    RETURN NEW;
END
$$ LANGUAGE plpgsql;

CREATE TRIGGER venta_estado_terminal
    BEFORE UPDATE ON venta
    FOR EACH ROW
EXECUTE FUNCTION venta_estado_terminal();

-- Auditoria de cada cambio de estado: es la traza request -> topicos -> fila (con topico, particion y offset).
CREATE TABLE venta_transicion (
    id          bigserial PRIMARY KEY,
    event_id    uuid        NOT NULL REFERENCES venta (event_id),
    desde       text,
    hacia       text        NOT NULL,
    fuente      text        NOT NULL CHECK (fuente IN ('CHECKOUT', 'ventas-procesadas', 'ventas-rechazadas', 'EXPIRACION')),
    reason      text,
    topic       text,
    "partition" integer,
    "offset"    bigint,
    at          timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX venta_transicion_evento_idx ON venta_transicion (event_id, id);

-- Outbox transaccional: la fila nace en la misma transaccion que la venta; el publicador la envia a Kafka despues.
CREATE TABLE outbox (
    id           bigserial PRIMARY KEY,
    event_id     uuid        NOT NULL,
    topic        text        NOT NULL,
    key          text        NOT NULL,
    payload      jsonb       NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz,
    attempts     integer     NOT NULL DEFAULT 0,
    last_error   text
);

CREATE INDEX outbox_pendientes_idx ON outbox (id) WHERE published_at IS NULL;
CREATE INDEX outbox_evento_idx ON outbox (event_id);
