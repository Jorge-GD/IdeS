package ide;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Una tarea de escritura por repo a la vez, entre procesos: la orden y la ventana piden el mismo cerrojo de fichero
 * (repos/&lt;id&gt;/escritura.lock). Si el proceso muere, el sistema lo suelta solo.
 */
public final class EscrituraLock implements AutoCloseable {

    public static final class BusyException extends RuntimeException {
        public BusyException(String message) {
            super(message);
        }
    }

    /**
     * Los cerrojos de fichero son del proceso: cerrar un segundo canal sobre el mismo fichero soltaría el primero.
     * Por eso dentro de la JVM se decide aquí, sin abrir el fichero.
     */
    private static final Set<Path> HELD_IN_THIS_JVM = ConcurrentHashMap.newKeySet();

    /** Tomar el cerrojo y mirarlo (enCurso) no se cruzan dentro de la JVM: mirar no hace fallar a quien lo pide en ese instante. */
    private static final Object GATE = new Object();

    private final Path file;
    private final FileChannel channel;
    private final FileLock lock;
    private boolean closed;

    private EscrituraLock(Path file, FileChannel channel, FileLock lock) {
        this.file = file;
        this.channel = channel;
        this.lock = lock;
    }

    /** Toma el cerrojo del repo o lanza BusyException con la frase que se le dice a quien llega segundo. */
    public static EscrituraLock acquire(Path file, String repoId) throws IOException {
        Path key = file.toAbsolutePath().normalize();
        synchronized (GATE) {
            if (!HELD_IN_THIS_JVM.add(key)) {
                throw busy(repoId);
            }
            try {
                Files.createDirectories(key.getParent());
                FileChannel channel = FileChannel.open(key, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                FileLock lock = null;
                try {
                    lock = channel.tryLock();
                } finally {
                    if (lock == null) {
                        channel.close();
                    }
                }
                if (lock == null) {
                    throw busy(repoId);
                }
                return new EscrituraLock(key, channel, lock);
            } catch (IOException | RuntimeException e) {
                HELD_IN_THIS_JVM.remove(key);
                throw e;
            }
        }
    }

    /**
     * Si hay una tarea de escritura en curso con este cerrojo, de esta JVM o de otro proceso (la orden, otra ventana).
     * Es el mismo cerrojo de fichero que decide el 409: lo mira intentando tomarlo y soltándolo al instante.
     */
    public static boolean enCurso(Path file) throws IOException {
        synchronized (GATE) {
            if (HELD_IN_THIS_JVM.contains(file.toAbsolutePath().normalize())) {
                return true;
            }
            if (!Files.exists(file)) {
                return false;
            }
            try (var _ = acquire(file, "")) {
                return false;
            } catch (BusyException e) {
                return true;
            }
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            lock.release();
            channel.close();
        } catch (IOException ignored) {
            // el proceso al acabar suelta el cerrojo de todos modos
        } finally {
            HELD_IN_THIS_JVM.remove(file);
        }
    }

    private static BusyException busy(String repoId) {
        return new BusyException("Ya hay una tarea de escritura en curso en el repositorio '" + repoId
                + "'. Espera a que acabe y vuelve a lanzarla.");
    }
}
