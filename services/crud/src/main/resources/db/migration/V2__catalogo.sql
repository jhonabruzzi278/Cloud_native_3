-- Catalogo inicial. Tiendas y productos del generador del laboratorio anterior (app/app), con precio fijo.

INSERT INTO tienda (id, nombre, formato, ciudad) VALUES
    ('paris-costanera',     'Paris Costanera Center',     'tienda', 'Santiago'),
    ('paris-vespucio',      'Paris Plaza Vespucio',       'tienda', 'Santiago'),
    ('paris-marina',        'Paris Marina Arauco',        'tienda', 'Viña del Mar'),
    ('paris-online',        'Paris Online',               'online', 'Santiago'),
    ('falabella-costanera', 'Falabella Costanera Center', 'tienda', 'Santiago'),
    ('falabella-oeste',     'Falabella Plaza Oeste',      'tienda', 'Santiago'),
    ('falabella-online',    'Falabella Online',           'online', 'Santiago');

INSERT INTO producto (id, nombre, categoria, precio_clp) VALUES
    (1,  'Polera algodón',        'ropa',         14990),
    (2,  'Jeans slim',            'ropa',         34990),
    (3,  'Zapatillas running',    'ropa',         59990),
    (4,  'Chaqueta cortaviento',  'ropa',         49990),
    (5,  'Arroz 1 kg',            'supermercado',  1690),
    (6,  'Leche 1 L',             'supermercado',  1190),
    (7,  'Café molido 250 g',     'supermercado',  5990),
    (8,  'Detergente 3 L',        'supermercado',  9990),
    -- Producto caro: 3 unidades superan MAX_SALE_TOTAL_CLP (10 000 000 por defecto) y ms-negocio la rechaza
    -- con MONTO_SOBRE_LIMITE. Sirve para el escenario de rechazo por regla de negocio.
    (9,  'Notebook gamer edición limitada', 'tecnologia', 3990000);

-- Producto inactivo: no se puede comprar (404 en el checkout) ni aparece en el catalogo.
INSERT INTO producto (id, nombre, categoria, precio_clp, activo) VALUES
    (10, 'Televisor descontinuado', 'tecnologia', 299990, false);
