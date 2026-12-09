package ide;

import java.util.List;
import javax.xml.parsers.SAXParser;
import javax.xml.stream.XMLInputFactory;
import org.xml.sax.SAXException;

/**
 * Quita los topes de entidades del JDK a los lectores de XML que no admiten DOCTYPE.
 *
 * <p>Desde el JDK 25 un documento con más de 100.000 caracteres de entidades falla con JAXP00010003 o JAXP00010004,
 * aunque sean las cinco predefinidas ({@code &quot;}, {@code &amp;}, {@code &lt;}, {@code &gt;}, {@code &apos;}): un informe
 * de surefire o un Excel de Sonar con 24.000 mensajes con comillas ya los pasa. Sin DOCTYPE no se puede declarar
 * ninguna entidad propia, así que el tope no protege de nada y sí rompe lecturas buenas.
 */
public final class XmlEntityLimits {

    private static final List<String> LIMITS = List.of(
            "jdk.xml.maxGeneralEntitySizeLimit",
            "jdk.xml.totalEntitySizeLimit");

    private XmlEntityLimits() {}

    public static void lift(SAXParser parser) throws SAXException {
        for (String limit : LIMITS) {
            parser.setProperty(limit, "0");
        }
    }

    public static void lift(XMLInputFactory factory) {
        for (String limit : LIMITS) {
            factory.setProperty(limit, 0);
        }
    }
}
