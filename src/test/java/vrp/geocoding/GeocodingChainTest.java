package vrp.geocoding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GeocodingChainTest {

    private static final Coordenada CABA = Coordenada.de(-34.6037, -58.3816);
    private static final Coordenada CORDOBA = Coordenada.de(-31.4201, -64.1888);

    @Test
    void siElPrincipalResuelveTodoNoConsultaElFallback() {
        ProveedorFalso principal = ProveedorFalso.exitoso("georef", CABA);
        ProveedorFalso fallback = ProveedorFalso.exitoso("nominatim", CORDOBA);
        GeocodingChain chain = new GeocodingChain(List.of(principal, fallback));

        Map<String, ResultadoGeocodificacion> resultados =
                chain.resolver(List.of(solicitud("A"), solicitud("B")));

        assertEquals(2, resultados.size());
        assertEquals("georef", resultados.get("A").proveedor());
        assertEquals("georef", resultados.get("B").proveedor());
        assertEquals(0, fallback.invocaciones());
    }

    @Test
    void soloLosFallosPasanAlSiguienteProveedor() {
        ProveedorFalso principal = ProveedorFalso.exitosoSi("georef", "A"::equals, CABA);
        ProveedorFalso fallback = ProveedorFalso.exitoso("nominatim", CORDOBA);
        GeocodingChain chain = new GeocodingChain(List.of(principal, fallback));

        Map<String, ResultadoGeocodificacion> resultados =
                chain.resolver(List.of(solicitud("A"), solicitud("B")));

        assertEquals("georef", resultados.get("A").proveedor());
        assertEquals("nominatim", resultados.get("B").proveedor());
        assertEquals(List.of("A", "B"), principal.idsRecibidos());
        assertEquals(List.of("B"), fallback.idsRecibidos());
    }

    @Test
    void unaExcepcionDelProveedorNoCortaLaCadena() {
        ProveedorFalso principal = ProveedorFalso.queLanza("georef");
        ProveedorFalso fallback = ProveedorFalso.exitoso("nominatim", CABA);
        GeocodingChain chain = new GeocodingChain(List.of(principal, fallback));

        Map<String, ResultadoGeocodificacion> resultados = chain.resolver(List.of(solicitud("A")));

        assertEquals("nominatim", resultados.get("A").proveedor());
        assertEquals(1, fallback.invocaciones());
    }

    @Test
    void unaCoordenadaFueraDeArgentinaCuentaComoFallo() {
        ProveedorFalso principal = ProveedorFalso.exitoso("georef", Coordenada.de(40.4168, -3.7038));
        ProveedorFalso fallback = ProveedorFalso.exitoso("nominatim", CABA);
        GeocodingChain chain = new GeocodingChain(List.of(principal, fallback));

        Map<String, ResultadoGeocodificacion> resultados = chain.resolver(List.of(solicitud("A")));

        assertEquals("nominatim", resultados.get("A").proveedor());
        assertEquals(List.of("A"), fallback.idsRecibidos());
    }

    @Test
    void siNadieResuelveDevuelveElMotivoFueraDeArea() {
        ProveedorFalso principal = ProveedorFalso.exitoso("georef", Coordenada.de(40.4168, -3.7038));
        GeocodingChain chain = new GeocodingChain(List.of(principal));

        ResultadoGeocodificacion resultado = chain.resolver(List.of(solicitud("A"))).get("A");

        assertTrue(resultado instanceof ResultadoGeocodificacion.Fallido);
        assertEquals(ResultadoGeocodificacion.MotivoFallo.FUERA_DE_AREA, resultado.motivoFallo());
    }

    @Test
    void unaRespuestaFaltanteSeTrataComoProveedorNoDisponible() {
        ProveedorFalso principal = ProveedorFalso.sinRespuesta("georef");
        ProveedorFalso fallback = ProveedorFalso.exitoso("nominatim", CABA);
        GeocodingChain chain = new GeocodingChain(List.of(principal, fallback));

        assertEquals("nominatim", chain.resolver(List.of(solicitud("A"))).get("A").proveedor());
    }

    @Test
    void priorizaElErrorMasInformativoEntreTodosLosProveedores() {
        ProveedorFalso principal = ProveedorFalso.fallido(
                "georef", ResultadoGeocodificacion.MotivoFallo.NO_ENCONTRADA);
        ProveedorFalso fallback = ProveedorFalso.fallido(
                "nominatim", ResultadoGeocodificacion.MotivoFallo.ERROR_COMUNICACION);
        GeocodingChain chain = new GeocodingChain(List.of(principal, fallback));

        ResultadoGeocodificacion resultado = chain.resolver(List.of(solicitud("A"))).get("A");

        assertEquals(ResultadoGeocodificacion.MotivoFallo.NO_ENCONTRADA, resultado.motivoFallo());
        assertEquals("georef", resultado.proveedor());
    }

    @Test
    void elExcesoDeCuotaPasaAlFallbackSinDuplicarSolicitudes() {
        ProveedorFalso principal = ProveedorFalso.conCuota("georef", 2, CABA);
        ProveedorFalso fallback = ProveedorFalso.exitoso("nominatim", CORDOBA);
        GeocodingChain chain = new GeocodingChain(List.of(principal, fallback));

        Map<String, ResultadoGeocodificacion> resultados = chain.resolver(
                List.of(solicitud("A"), solicitud("B"), solicitud("C"), solicitud("D")));

        assertEquals(4, resultados.size());
        assertEquals("georef", resultados.get("A").proveedor());
        assertEquals("georef", resultados.get("B").proveedor());
        assertEquals("nominatim", resultados.get("C").proveedor());
        assertEquals("nominatim", resultados.get("D").proveedor());
        assertEquals(List.of("C", "D"), fallback.idsRecibidos());
        assertEquals(1, fallback.invocaciones());
    }

    @Test
    void unaDireccionSinProvinciaNoSeEnviaAUnProveedorQueLaRequiere() {
        ProveedorFalso principal = ProveedorFalso.exitoso("georef", CABA)
                .conAceptacion(Direccion::validaParaGeoref);
        ProveedorFalso fallback = ProveedorFalso.exitoso("nominatim", CORDOBA);
        GeocodingChain chain = new GeocodingChain(List.of(principal, fallback));

        Direccion soloCalle = new Direccion("Av. Siempre Viva 742", "", "", "", null);
        Map<String, ResultadoGeocodificacion> resultados =
                chain.resolver(List.of(SolicitudGeocodificacion.de("A", soloCalle)));

        assertEquals("nominatim", resultados.get("A").proveedor());
        assertTrue(principal.idsRecibidos().isEmpty());
        assertEquals(List.of("A"), fallback.idsRecibidos());
    }

    @Test
    void unaDireccionNoAceptadaSiguePendienteAunqueOtrasSeResuelvan() {
        ProveedorFalso principal = ProveedorFalso.exitoso("georef", CABA)
                .conAceptacion(Direccion::validaParaGeoref);
        ProveedorFalso fallback = ProveedorFalso.exitoso("nominatim", CORDOBA);
        GeocodingChain chain = new GeocodingChain(List.of(principal, fallback));

        Direccion sinProvincia = new Direccion("Calle sin provincia 100", "", "", "", null);
        Map<String, ResultadoGeocodificacion> resultados = chain.resolver(List.of(
                SolicitudGeocodificacion.de("X", sinProvincia),
                solicitud("A")));

        assertEquals("georef", resultados.get("A").proveedor());
        assertEquals("nominatim", resultados.get("X").proveedor());
        assertEquals(List.of("A"), principal.idsRecibidos());
        assertEquals(List.of("X"), fallback.idsRecibidos());
    }

    @Test
    void elExcesoDeCuotaSeCalculaSobreLasDireccionesAceptadas() {
        ProveedorFalso principal = ProveedorFalso.conCuota("georef", 2, CABA)
                .conAceptacion(Direccion::validaParaGeoref);
        ProveedorFalso fallback = ProveedorFalso.exitoso("nominatim", CORDOBA);
        GeocodingChain chain = new GeocodingChain(List.of(principal, fallback));

        Direccion sinProvincia = new Direccion("Calle sin provincia 100", "", "", "", null);
        Map<String, ResultadoGeocodificacion> resultados = chain.resolver(List.of(
                SolicitudGeocodificacion.de("X", sinProvincia),
                solicitud("A"), solicitud("B"), solicitud("C")));

        assertEquals("georef", resultados.get("A").proveedor());
        assertEquals("georef", resultados.get("B").proveedor());
        assertEquals("nominatim", resultados.get("C").proveedor());
        assertEquals("nominatim", resultados.get("X").proveedor());
        assertEquals(List.of("X", "C"), fallback.idsRecibidos());
        assertEquals(1, fallback.invocaciones());
    }

    @Test
    void siNingunProveedorAceptaLaDireccionDevuelveDireccionInvalida() {
        ProveedorFalso principal = ProveedorFalso.exitoso("georef", CABA)
                .conAceptacion(Direccion::validaParaGeoref);
        GeocodingChain chain = new GeocodingChain(List.of(principal));

        Direccion sinDatos = new Direccion("", "", "", "", null);
        ResultadoGeocodificacion resultado =
                chain.resolver(List.of(SolicitudGeocodificacion.de("X", sinDatos))).get("X");

        assertEquals(ResultadoGeocodificacion.MotivoFallo.DIRECCION_INVALIDA, resultado.motivoFallo());
        assertTrue(principal.idsRecibidos().isEmpty());
    }

    @Test
    void unResultadoAproximadoPruebaElSiguienteProveedor() {
        // Nominatim sin la altura devuelve el centro de la calle: Georef puede interpolarla.
        ProveedorFalso principal = ProveedorFalso.aproximado("nominatim", CORDOBA, 0.5);
        ProveedorFalso fallback = ProveedorFalso.exitoso("georef", CABA);
        GeocodingChain chain = new GeocodingChain(List.of(principal, fallback));

        ResultadoGeocodificacion resultado = chain.resolver(List.of(solicitud("A"))).get("A");

        assertEquals("georef", resultado.proveedor());
        assertEquals(CABA, resultado.coordenada());
    }

    @Test
    void siNadieMejoraElAproximadoSeUsaElAproximado() {
        ProveedorFalso principal = ProveedorFalso.aproximado("nominatim", CORDOBA, 0.5);
        ProveedorFalso fallback = ProveedorFalso.fallido("georef",
                ResultadoGeocodificacion.MotivoFallo.PROVEEDOR_NO_DISPONIBLE);
        GeocodingChain chain = new GeocodingChain(List.of(principal, fallback));

        ResultadoGeocodificacion resultado = chain.resolver(List.of(solicitud("A"))).get("A");

        assertEquals("nominatim", resultado.proveedor());
        assertEquals(CORDOBA, resultado.coordenada());
    }

    @Test
    void unaListaVaciaNoInvocaProveedores() {
        ProveedorFalso principal = ProveedorFalso.exitoso("georef", CABA);
        GeocodingChain chain = new GeocodingChain(List.of(principal));

        assertTrue(chain.resolver(List.of()).isEmpty());
        assertEquals(0, principal.invocaciones());
    }

    @Test
    void validaEntradasDelConstructorYDeResolver() {
        assertThrows(IllegalArgumentException.class, () -> new GeocodingChain(List.of()));
        assertThrows(NullPointerException.class, () -> new GeocodingChain(null));

        GeocodingChain chain = new GeocodingChain(List.of(ProveedorFalso.exitoso("georef", CABA)));
        assertThrows(NullPointerException.class, () -> chain.resolver(null));
    }

    @Test
    void registraLosProveedoresEnElOrdenRecibido() {
        GeocodingChain chain = new GeocodingChain(List.of(
                ProveedorFalso.exitoso("georef", CABA),
                ProveedorFalso.exitoso("nominatim", CORDOBA)));

        assertEquals(List.of("georef", "nominatim"),
                chain.getProveedores().stream().map(GeocodingProvider::nombre).toList());
    }

    private static SolicitudGeocodificacion solicitud(String id) {
        return SolicitudGeocodificacion.de(id, Direccion.de("Calle " + id + " 100", "Haedo", "Buenos Aires"));
    }
}
