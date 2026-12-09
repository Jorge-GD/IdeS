package ide.nav;

/**
 * Arista del grafo de llamadas: {@code caller} invoca a {@code callee}.
 * {@code certain} es falso si hay mas de un destino posible o el tipo del receptor no se pudo resolver.
 */
public record CallEdge(MethodSymbol caller, MethodSymbol callee, boolean certain) {
}
