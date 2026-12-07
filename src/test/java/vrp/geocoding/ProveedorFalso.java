package vrp.geocoding;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Proveedor en memoria para tests: no hace HTTP y permite simular éxitos, fallos,
 * excepciones, cuotas y filtros de aceptación de direcciones.
 */
final class ProveedorFalso implements GeocodingProvider {

    private final String nombre;
    private final Function<SolicitudGeocodificacion, ResultadoGeocodificacion> comportamiento;
    private final Predicate<Direccion> aceptacion;
    private final boolean tieneCuota;
    private final int cuota;

    private final List<String> idsRecibidos = Collections.synchronizedList(new ArrayList<>());
    private final List<List<String>> llamadas = Collections.synchronizedList(new ArrayList<>());
    private volatile int invocaciones;

    private ProveedorFalso(
            String nombre,
            Function<SolicitudGeocodificacion, ResultadoGeocodificacion> comportamiento,
            Predicate<Direccion> aceptacion,
            boolean tieneCuota,
            int cuota) {
        this.nombre = nombre;
        this.comportamiento = comportamiento;
        this.aceptacion = aceptacion;
        this.tieneCuota = tieneCuota;
        this.cuota = cuota;
    }

    /** Resuelve todas las direcciones con la misma coordenada. */
    static ProveedorFalso exitoso(String nombre, Coordenada coordenada) {
        return new ProveedorFalso(nombre,
                s -> ResultadoGeocodificacion.Exitoso.de(coordenada, nombre),
                Direccion::tieneDatos, false, -1);
    }

    /** Resuelve todas con la coordenada dada pero con la confianza indicada (p. ej. sin altura). */
    static ProveedorFalso aproximado(String nombre, Coordenada coordenada, double confianza) {
        return new ProveedorFalso(nombre,
                s -> ResultadoGeocodificacion.Exitoso.de(coordenada, nombre, confianza),
                Direccion::tieneDatos, false, -1);
    }

    /** Resuelve solo los ids que cumplen la condición; el resto queda NO_ENCONTRADA. */
    static ProveedorFalso exitosoSi(String nombre, Predicate<String> condicion, Coordenada coordenada) {
        return new ProveedorFalso(nombre,
                s -> condicion.test(s.id())
                        ? ResultadoGeocodificacion.Exitoso.de(coordenada, nombre)
                        : ResultadoGeocodificacion.Fallido.de(
                                ResultadoGeocodificacion.MotivoFallo.NO_ENCONTRADA, "no encontrada", nombre),
                Direccion::tieneDatos, false, -1);
    }

    /** Falla todas las direcciones con el motivo indicado. */
    static ProveedorFalso fallido(String nombre, ResultadoGeocodificacion.MotivoFallo motivo) {
        return new ProveedorFalso(nombre,
                s -> ResultadoGeocodificacion.Fallido.de(motivo, "simulado", nombre),
                Direccion::tieneDatos, false, -1);
    }

    /** Simula un proveedor que no devuelve resultado para los ids solicitados. */
    static ProveedorFalso sinRespuesta(String nombre) {
        return new ProveedorFalso(nombre,
                s -> null,
                Direccion::tieneDatos, false, -1);
    }

    /** Lanza una RuntimeException durante la geocodificación. */
    static ProveedorFalso queLanza(String nombre) {
        return new ProveedorFalso(nombre,
                s -> {
                    throw new IllegalStateException("falla simulada de " + nombre);
                },
                Direccion::tieneDatos, false, -1);
    }

    /** Resuelve hasta {@code cuota} direcciones y marca el resto como CUOTA_EXCEDIDA. */
    static ProveedorFalso conCuota(String nombre, int cuota, Coordenada coordenada) {
        AtomicInteger restantes = new AtomicInteger(cuota);
        return new ProveedorFalso(nombre,
                s -> restantes.getAndUpdate(n -> n > 0 ? n - 1 : n) > 0
                        ? ResultadoGeocodificacion.Exitoso.de(coordenada, nombre)
                        : ResultadoGeocodificacion.Fallido.de(
                                ResultadoGeocodificacion.MotivoFallo.CUOTA_EXCEDIDA, "cuota simulada", nombre),
                Direccion::tieneDatos, true, cuota);
    }

    /** Reemplaza el criterio de aceptación de direcciones. */
    ProveedorFalso conAceptacion(Predicate<Direccion> criterio) {
        return new ProveedorFalso(nombre, comportamiento, criterio, tieneCuota, cuota);
    }

    @Override
    public String nombre() {
        return nombre;
    }

    @Override
    public boolean acepta(Direccion direccion) {
        return aceptacion.test(direccion);
    }

    @Override
    public Map<String, ResultadoGeocodificacion> geocodificar(List<SolicitudGeocodificacion> solicitudes) {
        invocaciones++;
        List<String> ids = new ArrayList<>(solicitudes.size());
        Map<String, ResultadoGeocodificacion> resultados = new LinkedHashMap<>();

        for (SolicitudGeocodificacion solicitud : solicitudes) {
            ids.add(solicitud.id());
            ResultadoGeocodificacion resultado = comportamiento.apply(solicitud);
            if (resultado != null) {
                resultados.put(solicitud.id(), resultado);
            }
        }

        idsRecibidos.addAll(ids);
        llamadas.add(List.copyOf(ids));
        return resultados;
    }

    @Override
    public boolean tieneCuota() {
        return tieneCuota;
    }

    @Override
    public int cuotaDisponible() {
        return cuota;
    }

    int invocaciones() {
        return invocaciones;
    }

    List<String> idsRecibidos() {
        return List.copyOf(idsRecibidos);
    }

    List<List<String>> llamadas() {
        return List.copyOf(llamadas);
    }
}
