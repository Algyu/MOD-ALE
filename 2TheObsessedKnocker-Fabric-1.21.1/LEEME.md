# The Obsessed Knocker — port a Java (Fabric 1.21.1)

Port del addon de Bedrock (original de @BabyTelloly y @dontkarton, traducción ES de Sr_Creeper201).
**Código fuente SIN COMPILAR NI PROBAR**: se escribió sin acceso a Minecraft/Fabric. Es probable que haya que corregir algunos errores de compilación.

## Compilar
Requisitos: JDK 21 y Gradle 8.8+ (o genera el wrapper con `gradle wrapper`).
    gradle build
El .jar queda en `build/libs/`. Instálalo en Fabric Loader 0.16+ con Fabric API para 1.21.1.
Si tu build de Fabric API difiere, cambia `fabric_version` en gradle.properties.

## Portado
- Entidad: 200 PV, inmunidades (caída, explosión, fuego, proyectiles, etc.), un solo Knocker en el mundo, aparición natural tras 2 días, huevo de aparición.
- Ciclo: acecho (evento leave cada 28 s), pathx, speels, ladrón (cofres), piro/face, psy, embestida (rush), golpe (hit), día/noche (cama, dormir), ziener (se recoloca si no lo miran), puertas/ventanas, regalos, guardián (obsesionado).
- Vínculo (scoreboard "bond"), tiers, `.bond`, género, modo pacífico.
- Los 91 diálogos de la entidad y todo el texto del Susurro (extraído literal a JSON).
- Chat: frases y órdenes básicas con coincidencia aproximada.
- Susurro: menú de cofre (Frases, Acciones, Inventario, Vínculo, Ajustes).
- Tareas (versión simplificada): minar (tabla de minerales original, 5 min fuera), cazar, cocinar, cultivar/replantar, ordenar cofres, casa. Desde el menú o por chat ("mina", "caza"...).
- Acciones: seguir, proteger, ven, esperar, cama, bailar, chocar manos, acariciar, abrazar.
- Texturas, modelo (jugador estándar), 17 sonidos, idiomas en/es.

## NO portado
- Tareas: minar, cultivar, cocinar, cazar, ordenar, construir, casa, ram, algoritmos.
- Animaciones personalizadas (knock, chest, hug, etc.) y cutscenes; UI dock con temas.
- Brillo emisivo, armas arco/tridente, tags `robin`/`nep`, eventos blast/evil.
- Sistema de activación/anti-duplicado del script (específico de Bedrock).

## Compilar sin instalar nada (GitHub)
1. Crea una cuenta gratis en github.com y un repositorio nuevo (New repository).
2. Sube TODO el contenido de esta carpeta (incluida la carpeta oculta .github) con "Add file > Upload files".
3. Pestaña "Actions" > "Compilar mod" > espera a que termine (check verde).
4. Entra en esa ejecución y descarga "the-obsessed-knocker-jar" (abajo, en Artifacts). Dentro está el .jar.
Si sale en rojo, abre el log y mándame el error.
