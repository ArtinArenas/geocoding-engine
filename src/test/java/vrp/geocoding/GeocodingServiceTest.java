package vrp.geocoding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import vrp.geocoding.ejemplos.GeocodingService;

class GeocodingServiceTest {

    private static final Coordenada CABA = Coordenada.de(-34.6037, -58.3816);

    @Test
    void separaExitosasYFallidasManteniendoElOrden() {
        GeocodingService servicio = servicio(ProveedorFalso.exitosoSi(
                "georef", id -> id.equals("A") || id.equals("C"), CABA));

        GeocodingService.ReporteGeocodificacion reporte = servicio.geocodificar(List.of(
                entrada("A", "Av. Rivadavia 17000"),
                entrada("B", "Calle Inexistente 123"),
                entrada("C", "Av. Cabildo 2200")));

        assertEquals(3, reporte.total());
        assertEquals(2, reporte.exitosas().size());
        assertEquals(1, reporte.fallidas().size());
        assertFalse(reporte.completo());

        assertEquals(List.of("A", "C"), reporte.exitosas().stream()
                .map(GeocodingService.CoordenadaResuelta::id).toList());
        assertEquals(CABA, reporte.exitosas().get(0).coordenada());
        assertEquals("georef", reporte.exitosas().get(0).proveedor());

        assertEquals("B", reporte.fallidas().get(0).id());
        assertEquals(ResultadoGeocodificacion.MotivoFallo.NO_ENCONTRADA,
                reporte.fallidas().get(0).motivo());
    }

    @Test
    void reporteCompletoCuandoTodasSeResuelven() {
        GeocodingService servicio = servicio(ProveedorFalso.exitoso("georef", CABA));

        GeocodingService.ReporteGeocodificacion reporte =
                servicio.geocodificar(List.of(entrada("A", "Calle 1"), entrada("B", "Calle 2")));

        assertTrue(reporte.completo());
        assertTrue(reporte.fallidas().isEmpty());
        assertEquals(2, reporte.exitosas().size());
    }

    @Test
    void loteVacioDevuelveReporteVacio() {
        GeocodingService servicio = servicio(ProveedorFalso.exitoso("georef", CABA));

        GeocodingService.ReporteGeocodificacion reporte = servicio.geocodificar(List.of());

        assertEquals(0, reporte.total());
        assertTrue(reporte.completo());
    }

    @Test
    void rechazaIdsDuplicados() {
        GeocodingService servicio = servicio(ProveedorFalso.exitoso("georef", CABA));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> servicio.geocodificar(List.of(
                        entrada("A", "Calle 1"),
                        entrada("A", "Calle 2"))));

        assertTrue(error.getMessage().contains("duplicado"));
    }

    @Test
    void rechazaIdVacio() {
        assertThrows(IllegalArgumentException.class,
                () -> new GeocodingService.DireccionEntrada("  ", "Calle 1", "", "", "", null));
    }

    @Test
    void geocodificaUnaSolaDireccion() {
        GeocodingService servicio = servicio(ProveedorFalso.exitoso("georef", CABA));

        ResultadoGeocodificacion resultado = servicio.geocodificar(
                "CLIENTE-1", Direccion.de("Av. Rivadavia 17000", "Haedo", "Buenos Aires"));

        assertTrue(resultado.esExitoso());
        assertEquals(CABA, resultado.coordenada());
    }

    @Test
    void porDefectoUsaLaConfiguracionDelEntorno() {
        GeocodingConfig cfg = GeocodingConfig.porDefecto();

        if (cfg.georefUrl() == null && cfg.nominatimUrl() == null) {
            assertThrows(IllegalStateException.class, GeocodingService::porDefecto);
            return;
        }

        GeocodingService servicio = GeocodingService.porDefecto();

        assertEquals(cfg.crearChain().getProveedores().stream()
                        .map(GeocodingProvider::nombre).toList(),
                servicio.engine().chain().getProveedores().stream()
                        .map(GeocodingProvider::nombre).toList());
    }

    private static GeocodingService servicio(GeocodingProvider proveedor) {
        return new GeocodingService(GeocodingEngine.crear(new GeocodingChain(List.of(proveedor))));
    }

    private static GeocodingService.DireccionEntrada entrada(String id, String calle) {
        return new GeocodingService.DireccionEntrada(
                id, calle, "Haedo", "Buenos Aires", null, null);
    }
}
