# Capturas de la consola de AWS

Laboratorio AWS Academy, `us-east-1`, 13-12-2026. Se ve el id de cuenta y el usuario del laboratorio; no hay claves.
El authorizer usa el issuer y la audiencia reales de Entra ID (capturas 13 y 14, repetidas tras registrar las apps).
Las capturas 18 y 19 son de la SPA en `localhost`.

| Captura | Qué demuestra | Criterio |
| --- | --- | --- |
| [01](01-ec2-instancias.jpg) | 5 máquinas activas, sin DNS público; un worker ya terminado por el autoscaling | INF-05, INF-06 |
| [02](02-vpc-mapa-subredes-rutas.jpg) | 6 subredes en 2 AZ y su tabla de rutas | INF-01 |
| [03](03-rutas-publica.jpg) · [04](04-rutas-app.jpg) · [05](05-rutas-datos.jpg) | Pública→IGW, aplicación→NAT y S3, datos sin ruta por defecto | INF-01, INF-02 |
| [06](06-sg-swarm.jpg) · [07](07-sg-rds.jpg) · [08](08-sg-kafka.jpg) · [09](09-sg-alb-publico.jpg) | Acceso por origen; solo el ALB público acepta Internet | INF-03, GW-05 |
| [10](10-balanceadores.jpg) · [11](11-target-group-bff.jpg) | ALB público e interno; destino del BFF sano | INF-07, GW-01 |
| [12](12-rds-red-y-seguridad.jpg) | RDS sin acceso público, en las subredes de datos | INF-04 |
| [13](13-apigw-authorizer.jpg) · [14](14-apigw-scope-checkout.jpg) | Authorizer JWT y scope `ventas.crear` en el checkout | GW-02 |
| [15](15-ssm-sesion-swarm.jpg) | Sesión SSM sin SSH: manager en `Drain`, worker `Ready`, réplicas completas | INF-06, SW-03, SW-05 |
| [16](16-asg-actividad.jpg) | Scale-out y scale-in automáticos por alarmas de CPU | ASG-02, ASG-04 |
| [17](17-asg-lifecycle-hooks.jpg) | Hooks de lanzamiento (`ABANDON`) y terminación (`CONTINUE`) | ASG-01, ASG-03 |
| [18](18-login-entra-claims-token.jpg) | Claims del access token real de Entra ID | EN-01 |
| [19](19-compra-via-api-gateway.jpg) | Compra `PROCESSED` desde la SPA contra API Gateway | GW-02 |
| [20](20-demo-cpu-alarma.jpg) | CPU al 100 % y alarma en rojo durante la demostración de caída | ASG-02 |
