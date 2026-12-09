(function (root) {
  "use strict";

  // A1c en la ventana: la parte pura. Nada de DOM ni de red: lo que dice el nucleo entra y sale como datos.
  // La vista (arreglo.js) las llama y pinta; aqui no se decide ningun resultado, solo se muestra lo que llega.

  const CLAVE_RUN = "idefalso.askActivo.";
  const AVISO_SIN_TEST = "Sin test que decida. Medido: con test, 45 de 45; sin él, 35 de 45";
  // Una tarea de escritura de fuera (la orden `ide ask --write` u otra ventana) tiene el cerrojo del repo: lo dice el servidor.
  const ESCRITURA_EN_CURSO = "Hay una tarea de escritura en curso en este repositorio (la orden u otra ventana): espera a que termine";
  const SPEC = /^[A-Za-z_$][\w$.]*(#[\w$*]+)?$/;
  const CLASE = /^[A-Za-z_$][\w$]*$/;
  const CLASE_CON_PAQUETE = /^[A-Za-z_$][\w$.]*$/;
  const METODO = /^[\w$]+$/;

  // ------------------------------------------------------------------ el campo «Test que decide»

  function claseDeFichero(file) {
    const base = String(file == null ? "" : file).replace(/\\/g, "/").split("/").pop();
    const m = /^([A-Za-z_$][\w$]*)\.java$/.exec(base);
    return m ? m[1] : "";
  }

  // Del nombre que da el veredicto («paquete.Clase.metodo()» o «Clase#metodo») a lo que acepta --test: «Clase#metodo».
  // Un nombre que el servidor no aceptaria no se propone entero: cae a la clase, y si ni eso, a la del fichero.
  function especificacionDe(test, file) {
    const raw = String(test == null ? "" : test).trim();
    let clase = "";
    let metodo = "";
    const almohadilla = raw.indexOf("#");
    if (almohadilla >= 0) {
      clase = raw.slice(0, almohadilla);
      metodo = raw.slice(almohadilla + 1);
    } else {
      const sinParametros = raw.replace(/\(.*$/, "");
      const punto = sinParametros.lastIndexOf(".");
      const ultimo = sinParametros.slice(punto + 1);
      if (punto < 0 || /^[A-Z]/.test(ultimo)) {
        clase = sinParametros;
      } else {
        clase = sinParametros.slice(0, punto);
        metodo = ultimo;
      }
    }
    metodo = metodo.replace(/\(.*$/, "").trim();
    const simple = CLASE_CON_PAQUETE.test(clase) ? clase.split(".").pop() : "";
    if (!CLASE.test(simple)) {
      const deFichero = claseDeFichero(file);
      return CLASE.test(deFichero) ? deFichero : "";
    }
    const spec = METODO.test(metodo) ? `${simple}#${metodo}` : simple;
    return SPEC.test(spec) ? spec : "";
  }

  // Los tests en rojo de «Problemas» como propuestas para el campo, sin repetir y en su orden.
  function proponerTests(failures) {
    const vistas = new Set();
    const out = [];
    for (const f of Array.isArray(failures) ? failures : []) {
      if (!f || typeof f !== "object") continue;
      const spec = especificacionDe(f.test, f.file);
      if (!spec || vistas.has(spec)) continue;
      vistas.add(spec);
      out.push({ spec, test: String(f.test || ""), file: String(f.file || ""), line: Number(f.line) || 0 });
    }
    return out;
  }

  function opcionesHtml(propuestas, esc) {
    return (propuestas || [])
      .map((p) => `<option value="${esc(p.spec)}" label="${esc(p.test)}"></option>`)
      .join("");
  }

  // ------------------------------------------------------------------ el boton de enviar

  // «activo»: hay una tarea en marcha en este repo (o se esta lanzando). «escritura»: otra tarea de escritura, de fuera.
  // «write»: la casilla Escritura. Sin test y con Escritura no se corta el paso: el boton pasa a decir «Lanzar sin test» y sale el aviso.
  function botonEnvio(o) {
    const write = Boolean(o && o.write);
    const test = String((o && o.test) || "").trim();
    if (o && o.activo) {
      return {
        etiqueta: "Trabajando…",
        disabled: true,
        tono: "",
        avisoSinTest: false,
        mostrarCampo: write,
        title: "Hay una tarea en marcha en este repositorio: espera a que termine o cancélala",
      };
    }
    if (o && o.escritura) {
      return {
        etiqueta: "Tarea en curso",
        disabled: true,
        tono: "",
        avisoSinTest: false,
        mostrarCampo: write,
        title: ESCRITURA_EN_CURSO,
      };
    }
    const sinTest = write && !test;
    return {
      etiqueta: sinTest ? "Lanzar sin test" : "Enviar",
      disabled: false,
      tono: sinTest ? "warn" : "",
      avisoSinTest: sinTest,
      mostrarCampo: write,
      title: sinTest ? "Lanzar el agente sin un test que decida (Intro)" : "Enviar mensaje (Intro)",
    };
  }

  // ------------------------------------------------------------------ la tarjeta del resultado

  function fichero(f) {
    const limpio = String(f == null ? "" : f).trim().replace(/\\/g, "/").replace(/^(\.\/)+/, "");
    return limpio === "." ? "" : limpio;
  }

  const DESCARTAR = { id: "descartar", etiqueta: "Descartar", primario: false };
  // Si el agente no se lanzó no hay cambios suyos que descartar: el botón solo cierra la tarjeta, y no pregunta.
  const CERRAR = { id: "cerrar", etiqueta: "Cerrar", primario: false };

  // La tarjeta con las palabras del nucleo. Nunca «hecho»: solo dice si pasa el test que decide.
  // Sin «resultado» (agente fallido, cancelado o en marcha) no hay tarjeta: de eso ya habla el aviso de siempre.
  function tarjeta(snap) {
    if (!snap || typeof snap !== "object" || !snap.resultado) return null;
    const resultado = String(snap.resultado);
    const intento = Number(snap.intento) > 0 ? Number(snap.intento) : 1;
    const test = String(snap.test || "");
    const nombre = test || "El test";
    const fallos = (Array.isArray(snap.fallo) ? snap.fallo : [])
      .filter((f) => f && typeof f === "object")
      .map((f) => {
        const fich = fichero(f.fichero);
        const linea = Number(f.linea);
        return { fichero: fich, linea: fich ? (Number.isFinite(linea) && linea > 0 ? linea : 1) : 0, mensaje: String(f.mensaje || "") };
      });
    const avisos = (Array.isArray(snap.avisos) ? snap.avisos : []).map(String);
    const base = { resultado, test, intento, fallos, avisos, agenteLanzado: snap.agenteLanzado !== false };
    const cierre = base.agenteLanzado ? DESCARTAR : CERRAR;
    switch (resultado) {
      case "PASA":
        return Object.assign(base, {
          tono: "st-ok",
          titulo: "Pasa el test que decide",
          insignia: `VERDE · intento ${intento}`,
          nota: `${nombre} pasa en el intento ${intento}. Solo dice eso: lo demás lo mira «Antes del push».`,
          botones: [{ id: "irAPrepush", etiqueta: "Ir a Antes del push", primario: true }, cierre],
        });
      case "NO_PASA":
        return Object.assign(base, {
          tono: "st-err",
          titulo: "No pasa el test que decide",
          insignia: `ROJO · intento ${intento}`,
          nota: `${nombre} no pasa en el intento ${intento}.`,
          botones: [{ id: "reintentar", etiqueta: "Reintentar con el fallo", primario: true }, cierre],
        });
      case "TEST_TOCADO":
        return Object.assign(base, {
          tono: "st-warn",
          titulo: "El test ha cambiado",
          insignia: `PUERTA · intento ${intento}`,
          nota: "El agente ha cambiado el fichero del test, así que no se da por bueno. Descarta los cambios y vuelve a lanzar.",
          botones: [cierre],
        });
      case "TEST_YA_PASA":
        return Object.assign(base, {
          tono: "st-ok",
          titulo: "El test ya pasaba",
          insignia: "0 llamadas",
          nota: `${nombre} ya pasaba antes de lanzar el agente, así que no decide nada. El agente no se ha lanzado (0 llamadas).`,
          botones: [{ id: "lanzarIgual", etiqueta: "Lanzar igual", primario: false }, cierre],
        });
      case "SIN_TEST":
        return Object.assign(base, {
          tono: "st-warn",
          titulo: "Sin test que decida",
          insignia: "SIN TEST",
          nota: "El agente ha terminado, pero ningún test lo ha comprobado.",
          botones: [cierre],
        });
      default:
        return Object.assign(base, {
          tono: "st-warn",
          titulo: `Resultado: ${resultado}`,
          insignia: resultado,
          nota: "La ventana no conoce este resultado; se enseña tal cual.",
          botones: [cierre],
        });
    }
  }

  // R5-8: cuando acabo un resultado que guardo el servidor: «de las 23:42», y con la fecha si no es de hoy.
  function cuandoAcabo(iso, ahora) {
    const d = new Date(iso || "");
    if (Number.isNaN(d.getTime())) return "";
    const dos = (n) => String(n).padStart(2, "0");
    const hm = `${dos(d.getHours())}:${dos(d.getMinutes())}`;
    const hoy = ahora instanceof Date ? ahora : new Date();
    return d.toDateString() === hoy.toDateString() ? `de las ${hm}` : `del ${dos(d.getDate())}/${dos(d.getMonth() + 1)} a las ${hm}`;
  }

  // «hora»: solo si la tarjeta no la produjo esta pagina sino que vuelve del servidor.
  function tarjetaHtml(vm, esc, hora) {
    if (!vm) return "";
    const cuando = cuandoAcabo(hora);
    const tag = vm.tono === "st-ok" ? "tag-ok" : (vm.tono === "st-err" ? "tag-err" : "tag-warn");
    const avisos = vm.avisos.map((a) => `<div class="hcard-warn">${esc(a)}</div>`).join("");
    const fallos = vm.fallos.map((f) => {
      const enlace = f.fichero
        ? `<button class="ref" type="button" data-file="${esc(f.fichero)}" data-line="${f.linea}">${esc(`${f.fichero}:${f.linea}`)}</button>`
        : "";
      return `<div class="arreglo-fallo">${enlace}<span class="v-errline">${esc(f.mensaje)}</span></div>`;
    }).join("");
    const botones = vm.botones
      .map((b) => `<button class="btn-sm${b.primario ? " btn-p" : ""}" type="button" data-arreglo="${esc(b.id)}">${esc(b.etiqueta)}</button>`)
      .join("");
    return `<div class="hcard arreglo-card ${esc(vm.tono)}" id="arregloCard" data-resultado="${esc(vm.resultado)}">`
      + `<div class="hcard-h"><span class="hcard-t">${esc(vm.titulo)}</span><span class="tag ${tag}">${esc(vm.insignia)}</span></div>`
      + avisos
      + `<p class="hcard-note">${esc(vm.nota)}</p>`
      + (cuando ? `<p class="hcard-note">Resultado guardado <time datetime="${esc(hora)}">${esc(cuando)}</time>.</p>` : "")
      + (fallos ? `<div class="arreglo-fallos">${fallos}</div>` : "")
      + `<div class="hcard-f"><div class="hcard-acts">${botones}</div></div>`
      + `</div>`;
  }

  // W2: la tarjeta de antes no vale como resultado de ahora si cambio el repo o la rama.
  function tarjetaVigente(entrada, repoId, rama) {
    return Boolean(entrada) && entrada.repo === repoId && String(entrada.rama || "") === String(rama || "");
  }

  // ------------------------------------------------------------------ W3: recargar no relanza

  function guardarRun(storage, repoId, run) {
    if (!storage || !repoId || !run || !run.runId) return;
    try {
      storage.setItem(CLAVE_RUN + repoId, JSON.stringify({
        runId: String(run.runId),
        tarea: String(run.tarea || ""),
        test: String(run.test || ""),
        intento: Number(run.intento) > 0 ? Number(run.intento) : 0,
      }));
    } catch (_) {
    }
  }

  function leerRun(storage, repoId) {
    if (!storage || !repoId) return null;
    try {
      const raw = storage.getItem(CLAVE_RUN + repoId);
      if (!raw) return null;
      const p = JSON.parse(raw);
      if (!p || typeof p.runId !== "string" || !p.runId) return null;
      return { runId: p.runId, tarea: String(p.tarea || ""), test: String(p.test || ""), intento: Number(p.intento) > 0 ? Number(p.intento) : 0 };
    } catch (_) {
      return null;
    }
  }

  function borrarRun(storage, repoId) {
    if (!storage || !repoId) return;
    try {
      storage.removeItem(CLAVE_RUN + repoId);
    } catch (_) {
    }
  }

  // El 409 del servidor dice que run esta trabajando: «Ya hay un ask en curso para el repositorio 'x' (runId=…)».
  function runIdDelConflicto(mensaje) {
    const m = /runId=([\w.\-]+)/.exec(String(mensaje == null ? "" : mensaje));
    return m ? m[1] : "";
  }

  // ------------------------------------------------------------------ W5: lo que rechaza el servidor, con su frase

  function frasePorRechazo(err) {
    const msg = String((err && err.message) || "");
    const status = err && err.status;
    if (status === 409) return `Ocupado: ${msg}`;
    if (status === 400) return `No se ha lanzado: ${msg}`;
    return `Error: ${msg}`;
  }

  const api = {
    CLAVE_RUN,
    AVISO_SIN_TEST,
    ESCRITURA_EN_CURSO,
    claseDeFichero,
    especificacionDe,
    proponerTests,
    opcionesHtml,
    botonEnvio,
    tarjeta,
    cuandoAcabo,
    tarjetaHtml,
    tarjetaVigente,
    guardarRun,
    leerRun,
    borrarRun,
    runIdDelConflicto,
    frasePorRechazo,
  };

  if (typeof module === "object" && module.exports) {
    module.exports = api;
  }
  root.IdeArreglo = api;
})(typeof globalThis !== "undefined" ? globalThis : this);
