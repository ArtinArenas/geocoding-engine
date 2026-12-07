package vrp.geocoding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GeocodingEngineTest {

    private static final Coordenada CABA = Coordenada.de(-34.6037, -58.3816);
    private static final Coordenada CORDOBA = Coordenada.de(-31.4201, -64.1888);

    @Test
    void geocodificaUnaSolaDireccionConSuId() {
        GeocodingEngine engine = motor(ProveedorFalso.exitoso("georef", CABA));

        ResultadoGeocodificacion resultado =
                engine.geocodificar("CLIENTE-1", Direccion.de("Av. Rivadavia 17000", "Haedo", "Buenos Aires"));

        assertTrue(resultado.esExitoso());
        assertEquals(CABA, resultado.coordenada());
    }

    @Test
    void geocodificarDireccionesGeneraIdsEstablesEnOrden() {
        GeocodingEngine engine = motor(ProveedorFalso.exitoso("georef", CABA));

        Map<String, ResultadoGeocodificacion> resultados = engine.geocodificarDirecciones(List.of(
                Direccion.de("Calle 1", "", "Buenos Aires"),
                Direccion.de("Calle 2", "", "Buenos Aires"),
                Direccion.de("Calle 3", "", "Buenos Aires")));

        assertEquals(List.of("ADDR-0", "ADDR-1", "ADDR-2"), List.copyOf(resultados.keySet()));
        assertTrue(resultados.values().stream().allMatch(ResultadoGeocodificacion::esExitoso));
    }

    @Test
    void geocodificarSolicitudesRespetaLosIdsDelLlamador() {
        GeocodingEngine engine = motor(ProveedorFalso.exitosoSi("georef", "E1"::equals, CABA));

        Map<String, ResultadoGeocodificacion> resultados = engine.geocodificarSolicitudes(List.of(
                SolicitudGeocodificacion.de("E1", Direccion.de("Calle 1", "", "Buenos Aires")),
                SolicitudGeocodificacion.de("E2", Direccion.de("Calle 2", "", "Buenos Aires"))));

        assertTrue(resultados.get("E1").esExitoso());
        assertEquals(ResultadoGeocodificacion.MotivoFallo.NO_ENCONTRADA, resultados.get("E2").motivoFallo());
    }

    @Test
    void loteVacioDevuelveMapaVacio() {
        GeocodingEngine engine = motor(ProveedorFalso.exitoso("georef", CABA));

        assertTrue(engine.geocodificarSolicitudes(List.of()).isEmpty());
        assertTrue(engine.geocodificarDirecciones(List.of()).isEmpty());
    }

    @Test
    void modoEstrictoDevuelveSoloCoordenadas() {
        GeocodingEngine engine = motor(ProveedorFalso.exitoso("georef", CABA));

        Map<String, Coordenada> coordenadas = engine.geocodificarExigiendoExito(List.of(
                SolicitudGeocodificacion.de("A", Direccion.de("Calle 1", "", "Buenos Aires")),
                SolicitudGeocodificacion.de("B", Direccion.de("Calle 2", "", "Buenos Aires"))));

        assertEquals(Map.of("A", CABA, "B", CABA), coordenadas);
    }

    @Test
    void modoEstrictoLanzaExcepcionConIdYMotivo() {
        GeocodingEngine engine = motor(ProveedorFalso.exitosoSi("georef", "A"::equals, CABA));

        GeocodingEngine.GeocodingException error = assertThrows(
                GeocodingEngine.GeocodingException.class,
                () -> engine.geocodificarExigiendoExito(List.of(
                        SolicitudGeocodificacion.de("A", Direccion.de("Calle 1", "", "Buenos Aires")),
                        SolicitudGeocodificacion.de("B", Direccion.de("Calle 2", "", "Buenos Aires")))));

        assertTrue(error.getMessage().contains("Fallaron 1 de 2"));
        assertTrue(error.getMessage().contains("B"));
        assertTrue(error.getMessage().contains("no fue encontrada"));
    }

    @Test
    void exponeLaCadenaConfigurada() {
        GeocodingChain chain = new GeocodingChain(List.of(ProveedorFalso.exitoso("georef", CABA)));

        assertSame(chain, GeocodingEngine.crear(chain).chain());
    }

    @Test
    void crearPorDefectoUsaLaConfiguracionDelEntorno() {
        GeocodingConfig cfg = GeocodingConfig.porDefecto();

        if (cfg.georefUrl() == null && cfg.nominatimUrl() == null) {
            assertThrows(IllegalStateException.class, GeocodingEngine::crearPorDefecto);
            return;
        }

        GeocodingEngine engine = GeocodingEngine.crearPorDefecto();

        assertEquals(nombres(cfg.crearChain()), nombres(engine.chain()));
    }

    private static List<String> nombres(GeocodingChain chain) {
        return chain.getProveedores().stream().map(GeocodingProvider::nombre).toList();
    }

    @Test
    void unaCadenaConFallbackResuelveConElSegundoProveedor() {
        GeocodingEngine engine = GeocodingEngine.crear(new GeocodingChain(List.of(
                ProveedorFalso.fallido("georef", ResultadoGeocodificacion.MotivoFallo.NO_ENCONTRADA),
                ProveedorFalso.exitoso("nominatim", CORDOBA))));

        ResultadoGeocodificacion resultado = engine.geocodificar(
                "X", Direccion.de("Calle 1", "", "Buenos Aires"));

        assertEquals("nominatim", resultado.proveedor());
        assertEquals(CORDOBA, resultado.coordenada());
    }

    private static GeocodingEngine motor(GeocodingProvider proveedor) {
        return GeocodingEngine.crear(new GeocodingChain(List.of(proveedor)));
    }
}
