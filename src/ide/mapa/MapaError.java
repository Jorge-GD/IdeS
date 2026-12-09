package ide.mapa;

/**
 * Error de uso de {@code ide mapa}: el mensaje ya esta escrito para el usuario.
 */
final class MapaError extends RuntimeException {

    MapaError(String message) {
        super(message);
    }
}
