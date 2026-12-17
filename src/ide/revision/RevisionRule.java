package ide.revision;

import java.util.Optional;

/**
 * La lista de comprobación cerrada de la revisión. El nombre corto es el que enseñan la orden y la ventana
 * (va en el JSON como reglaNombre); la descripción es lo que se le dice al agente.
 */
public enum RevisionRule {
    R1("Configuración",
            "Un valor que antes salía de la configuración (propiedad, perfil, variable de entorno, @Value) y ahora está fijo"
                    + " en el código; o una clave renombrada o borrada en un perfil y no en los demás."),
    R2("Bean o arranque",
            "Un bean, @Configuration o @ConditionalOn… que cambia y deja sin crear algo que otro necesita con los"
                    + " interruptores como en pre; un main que pasa de web a no web, o al revés."),
    R3("Test que no puede fallar",
            "Un test nuevo o cambiado que no puede fallar: monta el contexto a su manera (.web(NONE)), simula lo que debía"
                    + " probar o pasaría igual sin el cambio."),
    R4("Borrar o mover",
            "Borrar, sobrescribir o mover ficheros, filas o mensajes; una ruta, un filtro o una condición que cambia lo que"
                    + " se borra."),
    R5("Lógica sin explicar",
            "Lógica de negocio distinta que los asuntos de los commits no explican: una condición, un cálculo, un orden o"
                    + " un valor por defecto."),
    R6("Error que se pierde",
            "Un catch vacío o que solo escribe en el log y sigue; un null nuevo donde antes no llegaba; un recurso sin"
                    + " cerrar."),
    R7("Transacción o Batch",
            "@Transactional, reintentos, chunk o commit-interval, reinicio de un paso (allowStartIfComplete, saveState),"
                    + " hilos."),
    R8("Otro fallo", "Otro fallo que se verá al ejecutar y no encaja en las reglas anteriores.");

    private final String nombre;
    private final String descripcion;

    RevisionRule(String nombre, String descripcion) {
        this.nombre = nombre;
        this.descripcion = descripcion;
    }

    public String nombre() {
        return nombre;
    }

    public String descripcion() {
        return descripcion;
    }

    public static Optional<RevisionRule> of(String id) {
        if (id == null) {
            return Optional.empty();
        }
        for (RevisionRule rule : values()) {
            if (rule.name().equals(id)) {
                return Optional.of(rule);
            }
        }
        return Optional.empty();
    }
}
