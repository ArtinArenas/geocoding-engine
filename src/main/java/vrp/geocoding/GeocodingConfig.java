package vrp.geocoding;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * Configuración del motor de geocodificación.
 * Soporta carga desde archivo .properties y variables de entorno.
 * <p>
 * El orden de {@code ordenProveedores} define la prioridad de la cadena:
 * el primero es el proveedor principal y los siguientes son fallbacks.
 */
public record GeocodingConfig(
        String georefUrl,
        String nominatimUrl,
        String nominatimEmail,
        long nominatimPausaMs,
        int timeoutHttpSeg,
        List<String> ordenProveedores) {

    /** Orden por defecto: Nominatim local principal, Georef fallback. */
    public static final List<String> ORDEN_DEFECTO = List.of("nominatim", "georef");

    /** Proveedores implementados en este módulo (nombres usados en {@code Geocoding.orden}). */
    public static final Set<String> PROVEEDORES_CONOCIDOS = Set.of("georef", "nominatim");

    public GeocodingConfig {
        ordenProveedores = normalizarOrden(ordenProveedores);
    }

    /**
     * Constructor compatible con la versión anterior (sin orden explícito).
     * Usa el orden por defecto: Nominatim → Georef.
     */
    public GeocodingConfig(String georefUrl, String nominatimUrl, String nominatimEmail,
                           long nominatimPausaMs, int timeoutHttpSeg) {
        this(georefUrl, nominatimUrl, nominatimEmail, nominatimPausaMs, timeoutHttpSeg, ORDEN_DEFECTO);
    }

    /**
     * Crea una configuración leyendo las variables de entorno.
     * No embebe URLs: si GEOREF_URL y NOMINATIM_URL no están definidas,
     * la cadena queda sin proveedores y crearChain() lanza una excepción.
     */
    public static GeocodingConfig porDefecto() {
        return desdeProperties(new Properties());
    }

    /** Carga la configuración desde un archivo .properties. */
    public static GeocodingConfig desdeArchivo(Path archivo) throws IOException {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(archivo)) {
            p.load(in);
        }
        return desdeProperties(p);
    }

    /** Arma la configuración con valores del archivo, variables de entorno y por defecto. */
    public static GeocodingConfig desdeProperties(Properties p) {
        return new GeocodingConfig(
                textoConEnv(p, "Georef.url", "GEOREF_URL", null),
                textoConEnv(p, "Nominatim.url", "NOMINATIM_URL", null),
                textoConEnv(p, "Nominatim.email", "NOMINATIM_EMAIL", null),
                numeroConEnv(p, "Nominatim.pausaMs", "NOMINATIM_PAUSA_MS", 0),
                (int) numeroConEnv(p, "Http.timeoutSeg", "HTTP_TIMEOUT_SEG", 30),
                ordenConEnv(p, "Geocoding.orden", "GEOCODING_ORDEN", ORDEN_DEFECTO));
    }

    /**
     * Crea la cadena de proveedores (GeocodingChain) según la configuración.
     * Solo se incluyen los proveedores con URL configurada, en el orden indicado.
     */
    public GeocodingChain crearChain() {
        Map<String, GeocodingProvider> disponibles = new LinkedHashMap<>();

        if (georefUrl != null && !georefUrl.isBlank()) {
            disponibles.put("georef", new GeorefProvider(georefUrl, timeoutHttpSeg));
        }

        if (nominatimUrl != null && !nominatimUrl.isBlank()) {
            disponibles.put("nominatim",
                    new NominatimProvider(nominatimUrl, timeoutHttpSeg, nominatimEmail, nominatimPausaMs));
        }

        List<GeocodingProvider> proveedores = new ArrayList<>();
        for (String nombre : ordenProveedores) {
            GeocodingProvider proveedor = disponibles.get(nombre);
            if (proveedor != null) {
                proveedores.add(proveedor);
            }
        }

        if (proveedores.isEmpty()) {
            throw new IllegalStateException(
                    "No hay proveedores de geocodificación configurados. " +
                    "Configure Georef.url y/o Nominatim.url y verifique Geocoding.orden=" +
                    ordenProveedores);
        }

        return new GeocodingChain(proveedores);
    }

    /** Verifica si un nombre de proveedor está registrado en el módulo. */
    public static boolean proveedorConocido(String nombre) {
        return nombre != null && PROVEEDORES_CONOCIDOS.contains(nombre.trim().toLowerCase(Locale.ROOT));
    }

    /** Normaliza el orden: minúsculas, sin blancos, sin duplicados y validado. */
    private static List<String> normalizarOrden(List<String> orden) {
        if (orden == null || orden.isEmpty()) {
            return ORDEN_DEFECTO;
        }

        LinkedHashSet<String> limpio = new LinkedHashSet<>();
        for (String nombre : orden) {
            if (nombre == null || nombre.isBlank()) {
                continue;
            }
            String normalizado = nombre.trim().toLowerCase(Locale.ROOT);
            if (!PROVEEDORES_CONOCIDOS.contains(normalizado)) {
                throw new IllegalArgumentException(
                        "Proveedor desconocido en Geocoding.orden: '" + nombre + "'. " +
                        "Proveedores conocidos: " + PROVEEDORES_CONOCIDOS);
            }
            limpio.add(normalizado);
        }

        return limpio.isEmpty() ? ORDEN_DEFECTO : List.copyOf(limpio);
    }

    /** Lee un texto desde properties, variable de entorno o usa el valor por defecto. */
    private static String textoConEnv(Properties p, String claveProps, String claveEnv, String defecto) {
        String v = p.getProperty(claveProps);
        if (v != null && !v.isBlank()) return v.trim();
        String env = System.getenv(claveEnv);
        if (env != null && !env.isBlank()) return env.trim();
        return defecto;
    }

    /** Lee un número entero desde properties, variable de entorno o usa el valor por defecto. */
    private static long numeroConEnv(Properties p, String claveProps, String claveEnv, long defecto) {
        String v = p.getProperty(claveProps);
        if (v != null && !v.isBlank()) return Long.parseLong(v.trim());
        String env = System.getenv(claveEnv);
        if (env != null && !env.isBlank()) return Long.parseLong(env.trim());
        return defecto;
    }

    /** Lee el orden de proveedores desde properties (lista separada por comas) o variable de entorno. */
    private static List<String> ordenConEnv(Properties p, String claveProps, String claveEnv,
                                            List<String> defecto) {
        String v = p.getProperty(claveProps);
        if (v == null || v.isBlank()) {
            v = System.getenv(claveEnv);
        }
        if (v == null || v.isBlank()) {
            return defecto;
        }
        return List.of(v.split(","));
    }
}
