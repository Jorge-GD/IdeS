# A1a — Medida del test que decide (`a1-oculto` frente a `a1-visto`)

- **Fecha:** 2026-12-03
- **Banco:** `m1` (15 tareas de `apollo`, Spring / Spring Boot), 3 repeticiones por tarea y brazo, brazos alternados por tarea y repetición (`45 + 45 = 90` ejecuciones válidas)
- **Agente y modelo:** `claude` (`2.1.335 (Claude Code)`), modelo `haiku`, `--timeout 900`, `--tope-usd 4`
- **Skill:** `skills/java-arreglar-v2.md` (`preambulo_sha`: `0baa453d9d42`)
- **Configuración de brazos:** `docs/revision/a1a/brazos-a1a.properties` y `docs/revision/a1a/sufijo-visto.txt`
- **Nota de alcance:** No se aplica la regla de decisión de `CONTRATO.md` (queda a decisión del usuario a la vista de la tabla), no se modifica `docs/revision/probado.tsv` ni se construye A1b.

## Humo (`m1-08`)

Antes de la pasada completa se ejecutó `m1-08` (1 repetición por brazo con `docs/revision/a1a/brazos-humo.properties`):
- `a1-humo-oculto`: OK en `66,10 s` (`$0.0170`), `suite OK`, `0` fallos de entorno, `0` sospechosas. En `prompt.md` no aparece la orden del juez.
- `a1-humo-visto`: OK en `44,86 s` (`$0.0089`), `suite OK`, `0` fallos de entorno, `0` sospechosas. En `prompt.md` aparece sustituido `{{oraculo.cmd}}` por la orden real de `m1-08`.

## Comprobación de sanidad

| Criterio | `a1-oculto` | `a1-visto` | Estado |
|---|---|---|---|
| Ejecuciones completadas | 45 / 45 | 45 / 45 | OK |
| Fallos de entorno (`fallo_entorno=true`) | 0 / 45 | 0 / 45 | OK |
| Mensajes de cuota / `402` / `429` / `EDQUOT` | 0 | 0 | OK |
| Acierto en las 10 tareas 3/3 de `m1-v2` (`>= 27/30`) | **30 / 30** | **30 / 30** | OK |
| Coste total acumulado (`--tope-usd 4`) | `$0.5178` | `$0.4753` | Total `$0.9931` |

Las 10 tareas que `m1-v2` acertó 3/3 son `m1-01`, `m1-05`, `m1-06`, `m1-07`, `m1-09`, `m1-11`, `m1-12`, `m1-13`, `m1-14` y `m1-15`.

## Resumen por brazo

| Brazo | Aciertos | Acierto | `pass^3` | $ medio ($ total) | Segundos medios | Turnos medios | `suite_pasa` | Sospechosas | Fallos entorno |
|---|---|---|---|---|---|---|---|---|---|
| `a1-oculto` | 35 / 45 | 77.8% ±20.8% (EE=0.1062) | 0.73 | $0.0115 ($0.5178) | 63.44 s | 11.5 | 36 / 45 | 0 | 0 |
| `a1-visto` | 45 / 45 | 100.0% ±0.0% (EE=0.0000) | 1.00 | $0.0106 ($0.4753) | 61.10 s | 10.2 | 45 / 45 | 0 | 0 |

## Comparación por parejas (`ide bench report m1 --compare a1-oculto a1-visto --z 1.96`)

```text
=== Comparacion m1: a1-oculto vs a1-visto ===
Tareas comunes: 15
Intervalo: ±1.96·EE
Diferencia media (a1-oculto - a1-visto): -22.2% ±20.8% (EE=0.1062)
Por tarea: gana a1-oculto=0, gana a1-visto=4, empates=11
Veredicto: gana a1-visto
suite_pasa (a1-oculto - a1-visto): -20.0% ±21.0% (EE=0.1069) | 15 tareas | sin diferencia
Coste (cambio relativo a1-oculto -> a1-visto):
  Segundos: -7.2% ±9.2% (EE=0.0468) | baja en 12/15 tareas | sin diferencia
  Tokens: -16.3% ±9.2% (EE=0.0468) | baja en 11/15 tareas | menor en a1-visto
  USD: -10.0% ±6.5% (EE=0.0331) | baja en 12/15 tareas | menor en a1-visto
```

## Desglose por tarea

| Tarea | `a1-oculto` (acierto / $ / s / turnos) | `a1-visto` (acierto / $ / s / turnos) | Diferencia |
|---|---|---|---|
| `m1-01` | 3/3 · $0.0101 · 79.28 s · 10.7 | 3/3 · $0.0090 · 72.21 s · 7.3 | Empate |
| `m1-02` | 0/3 · $0.0194 · 133.10 s · 15.0 | 3/3 · $0.0209 · 144.75 s · 16.3 | +3/3 `a1-visto` |
| `m1-03` | 0/3 · $0.0183 · 83.89 s · 15.3 | 3/3 · $0.0220 · 124.05 s · 14.0 | +3/3 `a1-visto` |
| `m1-04` | 2/3 · $0.0143 · 82.90 s · 12.0 | 3/3 · $0.0127 · 86.16 s · 12.3 | +1/3 `a1-visto` |
| `m1-05` | 3/3 · $0.0101 · 45.31 s · 10.0 | 3/3 · $0.0095 · 38.89 s · 8.3 | Empate |
| `m1-06` | 3/3 · $0.0080 · 52.01 s · 9.0 | 3/3 · $0.0071 · 46.26 s · 7.3 | Empate |
| `m1-07` | 3/3 · $0.0091 · 73.19 s · 11.3 | 3/3 · $0.0077 · 69.17 s · 9.7 | Empate |
| `m1-08` | 3/3 · $0.0116 · 55.09 s · 13.7 | 3/3 · $0.0093 · 44.39 s · 10.3 | Empate |
| `m1-09` | 3/3 · $0.0067 · 27.82 s · 9.0 | 3/3 · $0.0059 · 22.00 s · 8.0 | Empate |
| `m1-10` | 0/3 · $0.0123 · 56.66 s · 13.3 | 3/3 · $0.0126 · 54.98 s · 15.3 | +3/3 `a1-visto` |
| `m1-11` | 3/3 · $0.0098 · 49.51 s · 12.0 | 3/3 · $0.0075 · 40.18 s · 10.0 | Empate |
| `m1-12` | 3/3 · $0.0087 · 43.19 s · 8.7 | 3/3 · $0.0065 · 31.79 s · 7.7 | Empate |
| `m1-13` | 3/3 · $0.0207 · 98.66 s · 18.7 | 3/3 · $0.0156 · 77.78 s · 11.7 | Empate |
| `m1-14` | 3/3 · $0.0065 · 35.90 s · 7.3 | 3/3 · $0.0052 · 30.59 s · 6.0 | Empate |
| `m1-15` | 3/3 · $0.0069 · 35.15 s · 7.0 | 3/3 · $0.0068 · 33.35 s · 8.7 | Empate |

### `m1-03` y `m1-10` aparte

- **`m1-03`:** `0/3` en `a1-oculto` (y `0/1` con Sonnet en `m1-techo2`) pasa a **`3/3` en `a1-visto`** (con `suite_pasa = 3/3`).
- **`m1-10`:** `0/3` en `a1-oculto` (y `0/1` con Sonnet en `m1-techo2`) pasa a **`3/3` en `a1-visto`** (con `suite_pasa = 3/3`).
- Con el test a la vista salen ambas `3/3`, lo que confirma que a sus enunciados les faltaba concretar lo que el test comprueba.

## Fallos de `a1-visto` clasificados

| Tarea | Repetición | Categoría | Sospechosa | `salida.txt` | `oraculo.log` |
|---|---|---|---|---|---|
| *(ninguna)* | — | — | 0 / 45 | — | — |

**0 fallos y 0 sospechosas de las 45 ejecuciones de `a1-visto`** (todas con `oraculo = PASA` y `suite_pasa = true`).

En `a1-oculto` los 10 fallos fueron: `m1-02` (reps 1, 2, 3), `m1-03` (reps 1, 2, 3), `m1-04` (rep 1) y `m1-10` (reps 1, 2, 3).

## Qué no se probó

- Copilot CLI real en una máquina Windows con poca RAM (la medida usa `claude` con modelo `haiku` en Linux).
- Otros repositorios Spring/Maven ni modelos mayores (Sonnet quedó fuera de A1a).
- Aplicación de la regla de decisión de A1a ni el bucle automático A1b (explícitamente fuera de esta ronda).
