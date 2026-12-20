# WeBoss Admin

Panel de Windows para un proyecto de Supabase con Amigos de WeBoss. El ejecutable usa .NET Desktop Runtime 8. El código del panel se compila con:

```powershell
dotnet publish .\WeBossAdmin.csproj -c Release -r win-x64 --self-contained false -p:PublishSingleFile=true
```

## Conexión

1. Aplica las migraciones de `supabase/migrations` del proyecto WeBoss en orden. Coordina la migración de acceso con la entrega de la APK compatible.
2. Usa la referencia del proyecto y un token personal de Supabase con acceso a ese proyecto. Introduce el token en la ventana. El programa lo mantiene en memoria durante la sesión y envía las consultas únicamente a la API oficial de Supabase.
3. Usa una APK de WeBoss configurada para el mismo proyecto y con la lectura de intervalos del panel incluida. Las compilaciones anteriores siguen con sus tiempos fijos.

El panel actualiza los perfiles, solicitudes y tamaño de la base una vez por minuto mientras permanece abierto. Los perfiles muestran el nombre visible, el ID, la fecha de registro y el estado. El servidor registra el tamaño aproximado de las respuestas JSON de Amigos, sin almacenar en las estadísticas su contenido. Esta estimación usa una ventana de 30 días y excluye cabeceras, autenticación y los otros servicios de la organización. Usa el enlace **Uso oficial** para comprobar la cifra facturada por Supabase. Puedes anotarla en el panel para obtener avisos del 60 %, 80 % y 95 % durante la sesión.

Los tres escenarios cambian en Supabase el tiempo entre consultas y señales de presencia. Las versiones compatibles leen el ajuste al recibir una de esas respuestas. Los cambios de canción se comunican cuando ocurren y el estado caduca tras 60 segundos sin señal. Los botones no cambian el plan de Supabase.

En **Acceso a Amigos**, pulsa **Actualizar lista**, selecciona una solicitud y apruébala para ver el código de seis cifras. Copia el código y entrégalo tú a la cuenta que lo solicitó. El código es de un solo uso y caduca a las 48 horas o tras cinco intentos fallidos. Desde el mismo panel puedes rechazar solicitudes, regenerar códigos y retirar accesos concedidos.

[Uso oficial y tráfico saliente](https://supabase.com/docs/guides/platform/manage-your-usage/egress)

## Vista previa

El botón **Vista previa** muestra el gráfico y las tarjetas con datos de ejemplo. Los controles que escriben en Supabase quedan desactivados en ese modo.

El fondo usa el logo de WeBoss detrás de las tarjetas translúcidas.
