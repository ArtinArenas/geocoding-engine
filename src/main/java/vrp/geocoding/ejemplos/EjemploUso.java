package vrp.geocoding.ejemplos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import vrp.geocoding.Coordenada;
import vrp.geocoding.Direccion;
import vrp.geocoding.GeocodingEngine;
import vrp.geocoding.ResultadoGeocodificacion;
import vrp.geocoding.SolicitudGeocodificacion;

/**
 * Ejemplos de uso del motor de geocodificación desde código Java.
 * <p>
 * Ejecutar con Maven (desde la raíz del proyecto):
 * <pre>
 * mvn -q -o compile -pl geocoding-engine
 * mvn -q -o exec:java -pl geocoding-engine -Dexec.mainClass=vrp.geocoding.ejemplos.EjemploUso
 * </pre>
 * o desde el IDE ejecutando {@link #main(String[])}.
 * <p>
 * Los ejemplos hacen llamadas HTTP reales a los proveedores configurados
 * (Nominatim local y, si está configurado, Georef).
 */
public final class EjemploUso {

    public static void main(String[] args) throws IOException {
        GeocodingService servicio = crearServicio();

        System.out.println("Proveedores en orden de prioridad:");
        servicio.engine().chain().getProveedores()
                .forEach(p -> System.out.println("  - " + p.nombre()
                        + " (cuota=" + p.tieneCuota() + ", lotes=" + p.soportaLotes() + ")"));

        ejemploUnaDireccion(servicio);
        ejemploLote(servicio);
        ejemploModoEstricto(servicio);
    }

    /** 1) Una sola dirección: devuelve coordenada o motivo de fallo. */
    private static void ejemploUnaDireccion(GeocodingService servicio) {
        System.out.println("\n== 1. Una sola dirección ==");

        ResultadoGeocodificacion resultado = servicio.geocodificar(
                "CLIENTE-1",
                Direccion.de("Av. Rivadavia 17000", "Haedo", "Buenos Aires"));

        switch (resultado) {
            case ResultadoGeocodificacion.Exitoso ok ->
                    System.out.printf("%s -> %s (proveedor=%s, confianza=%.2f)%n",
                            "CLIENTE-1", ok.coordenada(), ok.proveedor(), ok.confianza());
            case ResultadoGeocodificacion.Fallido fallo ->
                    System.out.printf("%s -> NO RESUELTA: %s (%s) [%s]%n",
                            "CLIENTE-1", fallo.motivo().descripcion(), fallo.detalle(), fallo.proveedor());
        }
    }

    /** 2) Lote con ids propios, ideal para el endpoint POST /geocodificar de una API. */
    private static void ejemploLote(GeocodingService servicio) {
        System.out.println("\n== 2. Lote de direcciones ==");

        List<GeocodingService.DireccionEntrada> entradas = List.of(
                new GeocodingService.DireccionEntrada(
                        "CLIENTE-1", "Av. Rivadavia 17000", "Haedo", "Buenos Aires", "1706", null),
                new GeocodingService.DireccionEntrada(
                        "CLIENTE-2", "Av. Cabildo 2200", "Belgrano", "Ciudad Autónoma de Buenos Aires", null, null),
                new GeocodingService.DireccionEntrada(
                        "CLIENTE-3", "Calle 50 800", "La Plata", "Buenos Aires", "1900", null));

        GeocodingService.ReporteGeocodificacion reporte = servicio.geocodificar(entradas);

        System.out.println("Total: " + reporte.total()
                + " | exitosas: " + reporte.exitosas().size()
                + " | fallidas: " + reporte.fallidas().size()
                + " | completo: " + reporte.completo());

        reporte.exitosas().forEach(c -> System.out.printf(
                "  OK  %s -> lat=%.6f lon=%.6f (%s)%n",
                c.id(), c.coordenada().lat(), c.coordenada().lon(), c.proveedor()));

        reporte.fallidas().forEach(f -> System.out.printf(
                "  ERR %s -> %s (%s)%n", f.id(), f.motivo().descripcion(), f.detalle()));
    }

    /**
     * 3) Modo estricto: si una sola dirección falla, lanza excepción.
     * Útil cuando la API no puede continuar sin todas las coordenadas.
     */
    private static void ejemploModoEstricto(GeocodingService servicio) {
        System.out.println("\n== 3. Modo estricto (todas o excepción) ==");

        List<SolicitudGeocodificacion> solicitudes = List.of(
                SolicitudGeocodificacion.de("CLIENTE-1",
                        Direccion.de("Av. Rivadavia 17000", "Haedo", "Buenos Aires")),
                SolicitudGeocodificacion.de("CLIENTE-3",
                        Direccion.de("Calle 50 800", "La Plata", "Buenos Aires")));

        try {
            Map<String, Coordenada> coordenadas = servicio.engine().geocodificarExigiendoExito(solicitudes);
            coordenadas.forEach((id, coord) -> System.out.printf("  OK  %s -> %s%n", id, coord));
        } catch (GeocodingEngine.GeocodingException e) {
            System.err.println("  No se pudo resolver el lote: " + e.getMessage());
        }
    }

    /** Carga geocoding.properties si existe; si no, usa la configuración por defecto. */
    private static GeocodingService crearServicio() throws IOException {
        Path archivo = Path.of("geocoding.properties");
        if (Files.exists(archivo)) {
            System.out.println("Configuración: " + archivo.toAbsolutePath());
            return GeocodingService.desdeArchivo(archivo);
        }

        System.out.println("No se encontró geocoding.properties, se usan las variables de entorno");
        return GeocodingService.porDefecto();
    }

    private EjemploUso() {
    }
}
