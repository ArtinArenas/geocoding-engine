package vrp.geocoding.ejemplos;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import vrp.geocoding.Coordenada;
import vrp.geocoding.Direccion;
import vrp.geocoding.GeocodingConfig;
import vrp.geocoding.GeocodingEngine;
import vrp.geocoding.ResultadoGeocodificacion;
import vrp.geocoding.SolicitudGeocodificacion;

/**
 * Servicio de aplicación listo para inyectar en una API (Spring, Quarkus, etc.).
 * <p>
 * El motor solo recibe direcciones y devuelve coordenadas: este servicio no persiste nada,
 * no guarda caché y no conoce el dominio de ruteo. Es una capa fina y sin estado propio
 * sobre {@link GeocodingEngine}, pensada para ser un bean singleton.
 * <p>
 * Ejemplo de uso:
 * <pre>{@code
 * GeocodingService servicio = GeocodingService.desdeArchivo(Path.of("geocoding.properties"));
 * ReporteGeocodificacion reporte = servicio.geocodificar(List.of(
 *         new GeocodingService.DireccionEntrada("CLIENTE-1",
 *                 "Av. Rivadavia 17000", "Haedo", "Buenos Aires", "1706", null)));
 *
 * reporte.exitosas().forEach(c -> System.out.println(c.id() + " -> " + c.coordenada()));
 * reporte.fallidas().forEach(f -> System.err.println(f.id() + ": " + f.motivo().descripcion()));
 * }</pre>
 */
public final class GeocodingService {

    private final GeocodingEngine engine;

    public GeocodingService(GeocodingEngine engine) {
        this.engine = Objects.requireNonNull(engine, "engine no puede ser null");
    }

    /** Crea el servicio leyendo la configuración desde un archivo .properties. */
    public static GeocodingService desdeArchivo(Path archivo) throws IOException {
        return new GeocodingService(GeocodingEngine.crear(GeocodingConfig.desdeArchivo(archivo)));
    }

    /** Crea el servicio con la configuración del entorno (GEOREF_URL, NOMINATIM_URL, etc.). */
    public static GeocodingService porDefecto() {
        return new GeocodingService(GeocodingEngine.crearPorDefecto());
    }

    /** Expone el motor subyacente para casos avanzados (inspección de la cadena, tests). */
    public GeocodingEngine engine() {
        return engine;
    }

    /**
     * Geocodifica un lote de direcciones manteniendo el orden y los ids de entrada.
     *
     * @param entradas direcciones a resolver; los ids deben ser únicos y no vacíos
     * @return reporte con exitosas y fallidas (nunca lanza excepción por direcciones no encontradas)
     */
    public ReporteGeocodificacion geocodificar(List<DireccionEntrada> entradas) {
        Objects.requireNonNull(entradas, "entradas no puede ser null");

        Set<String> ids = new LinkedHashSet<>();
        List<SolicitudGeocodificacion> solicitudes = new ArrayList<>(entradas.size());
        for (DireccionEntrada entrada : entradas) {
            if (!ids.add(entrada.id())) {
                throw new IllegalArgumentException("Id de dirección duplicado: " + entrada.id());
            }
            solicitudes.add(SolicitudGeocodificacion.de(entrada.id(), entrada.aDireccion()));
        }

        Map<String, ResultadoGeocodificacion> resultados = engine.geocodificarSolicitudes(solicitudes);

        List<CoordenadaResuelta> exitosas = new ArrayList<>();
        List<FalloGeocodificacion> fallidas = new ArrayList<>();

        for (DireccionEntrada entrada : entradas) {
            ResultadoGeocodificacion resultado = resultados.get(entrada.id());
            if (resultado instanceof ResultadoGeocodificacion.Exitoso exitoso) {
                exitosas.add(new CoordenadaResuelta(
                        entrada.id(), exitoso.coordenada(), exitoso.proveedor(), exitoso.confianza()));
            } else if (resultado instanceof ResultadoGeocodificacion.Fallido fallido) {
                fallidas.add(new FalloGeocodificacion(
                        entrada.id(), fallido.motivo(), fallido.detalle(), fallido.proveedor()));
            } else {
                fallidas.add(new FalloGeocodificacion(
                        entrada.id(),
                        ResultadoGeocodificacion.MotivoFallo.SIN_COORDENADAS_VALIDAS,
                        "El motor no devolvió resultado para la dirección",
                        "none"));
            }
        }

        return new ReporteGeocodificacion(exitosas, fallidas);
    }

    /**
     * Geocodifica una sola dirección con id explícito.
     * Útil cuando la API recibe un único punto de interés.
     */
    public ResultadoGeocodificacion geocodificar(String id, Direccion direccion) {
        Objects.requireNonNull(id, "id no puede ser null");
        Objects.requireNonNull(direccion, "direccion no puede ser null");
        return engine.geocodificar(id, direccion);
    }

    /**
     * Dirección tal como la recibe una API REST (por ejemplo, desde el body JSON).
     * Todos los campos salvo {@code id} y {@code calle} son opcionales.
     */
    public record DireccionEntrada(
            String id,
            String calle,
            String localidad,
            String provincia,
            String codigoPostal,
            String pais) {

        public DireccionEntrada {
            Objects.requireNonNull(id, "id no puede ser null");
            if (id.isBlank()) {
                throw new IllegalArgumentException("id no puede estar vacío");
            }
            id = id.trim();
        }

        public static DireccionEntrada de(String id, String calle, String localidad, String provincia) {
            return new DireccionEntrada(id, calle, localidad, provincia, null, null);
        }

        public Direccion aDireccion() {
            return new Direccion(calle, localidad, provincia, codigoPostal, pais);
        }
    }

    /** Coordenada resuelta para un id de entrada. */
    public record CoordenadaResuelta(
            String id,
            Coordenada coordenada,
            String proveedor,
            double confianza) {
    }

    /** Dirección que no pudo resolverse, con el motivo informado por el motor. */
    public record FalloGeocodificacion(
            String id,
            ResultadoGeocodificacion.MotivoFallo motivo,
            String detalle,
            String proveedor) {
    }

    /**
     * Resultado completo de un lote: las exitosas y las fallidas.
     * No hay excepciones por direcciones no encontradas; el llamador decide qué hacer.
     */
    public record ReporteGeocodificacion(
            List<CoordenadaResuelta> exitosas,
            List<FalloGeocodificacion> fallidas) {

        public ReporteGeocodificacion {
            exitosas = List.copyOf(exitosas);
            fallidas = List.copyOf(fallidas);
        }

        public int total() {
            return exitosas.size() + fallidas.size();
        }

        /** Indica si todas las direcciones se resolvieron. */
        public boolean completo() {
            return fallidas.isEmpty();
        }
    }
}
