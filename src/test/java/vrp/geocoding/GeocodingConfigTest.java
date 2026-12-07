package vrp.geocoding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GeocodingConfigTest {

    @Test
    void porDefectoLeeLasVariablesDeEntorno() {
        GeocodingConfig cfg = GeocodingConfig.porDefecto();

        assertEquals(valorEnv("GEOREF_URL"), cfg.georefUrl());
        assertEquals(valorEnv("NOMINATIM_URL"), cfg.nominatimUrl());
        assertEquals(30, cfg.timeoutHttpSeg());
        assertEquals(GeocodingConfig.ORDEN_DEFECTO, cfg.ordenProveedores());
    }

    @Test
    void desdePropertiesLeeValoresYRecortaEspacios() {
        Properties p = new Properties();
        p.setProperty("Georef.url", " http://georef.local ");
        p.setProperty("Nominatim.url", " http://nominatim.local ");
        p.setProperty("Nominatim.email", " dev@example.com ");
        p.setProperty("Nominatim.pausaMs", " 250 ");
        p.setProperty("Http.timeoutSeg", " 12 ");

        GeocodingConfig cfg = GeocodingConfig.desdeProperties(p);

        assertEquals("http://georef.local", cfg.georefUrl());
        assertEquals("http://nominatim.local", cfg.nominatimUrl());
        assertEquals("dev@example.com", cfg.nominatimEmail());
        assertEquals(250, cfg.nominatimPausaMs());
        assertEquals(12, cfg.timeoutHttpSeg());
    }

    @Test
    void desdePropertiesInterpretaElOrdenSeparadoPorComas() {
        Properties p = new Properties();
        p.setProperty("Georef.url", "http://georef.local");
        p.setProperty("Nominatim.url", "http://nominatim.local");
        p.setProperty("Geocoding.orden", " Nominatim , Georef ");

        GeocodingConfig cfg = GeocodingConfig.desdeProperties(p);

        assertEquals(List.of("nominatim", "georef"), cfg.ordenProveedores());
    }

    @Test
    void desdeArchivoCargaUnPropertiesReal(@TempDir Path tempDir) throws IOException {
        Path archivo = tempDir.resolve("geocoding.properties");
        Files.writeString(archivo, """
                Georef.url=http://georef.local
                Nominatim.url=http://nominatim.local
                Nominatim.email=dev@example.com
                Nominatim.pausaMs=100
                Http.timeoutSeg=15
                Geocoding.orden=nominatim,georef
                """);

        GeocodingConfig cfg = GeocodingConfig.desdeArchivo(archivo);

        assertEquals("http://georef.local", cfg.georefUrl());
        assertEquals("http://nominatim.local", cfg.nominatimUrl());
        assertEquals(100, cfg.nominatimPausaMs());
        assertEquals(List.of("nominatim", "georef"), cfg.ordenProveedores());
    }

    @Test
    void crearChainRespetaElOrdenConfigurado() {
        GeocodingConfig cfg = new GeocodingConfig(
                "http://georef.local", "http://nominatim.local", "", 0, 5,
                List.of("nominatim", "georef"));

        GeocodingChain chain = cfg.crearChain();

        assertEquals(List.of("nominatim", "georef"), nombres(chain));
    }

    @Test
    void crearChainOmiteProveedoresSinUrl() {
        GeocodingConfig cfg = new GeocodingConfig(
                null, "http://nominatim.local", "", 0, 5,
                List.of("georef", "nominatim"));

        assertEquals(List.of("nominatim"), nombres(cfg.crearChain()));
    }

    @Test
    void crearChainFallaSiNoHayNingunProveedorConfigurado() {
        GeocodingConfig cfg = new GeocodingConfig(
                " ", null, "", 0, 5, List.of("georef", "nominatim"));

        IllegalStateException error = assertThrows(IllegalStateException.class, cfg::crearChain);
        assertTrue(error.getMessage().contains("No hay proveedores"));
    }

    @Test
    void normalizaElOrdenAEspaciosMinusculasYSinDuplicados() {
        GeocodingConfig cfg = new GeocodingConfig(
                "http://georef.local", "http://nominatim.local", "", 0, 5,
                List.of(" Georef ", "GEOREF", "nominatim", "  "));

        assertEquals(List.of("georef", "nominatim"), cfg.ordenProveedores());
    }

    @Test
    void ordenVacioUsaElOrdenPorDefecto() {
        GeocodingConfig cfg = new GeocodingConfig(
                "http://georef.local", null, "", 0, 5, List.of());

        assertEquals(GeocodingConfig.ORDEN_DEFECTO, cfg.ordenProveedores());
    }

    @Test
    void rechazaProveedoresDesconocidosEnElOrden() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new GeocodingConfig("http://georef.local", null, "", 0, 5, List.of("google")));

        assertTrue(error.getMessage().contains("google"));
        assertTrue(error.getMessage().contains("Proveedores conocidos"));
    }

    @Test
    void constructorSinOrdenMantieneCompatibilidad() {
        GeocodingConfig cfg = new GeocodingConfig("http://georef.local", null, "", 0, 5);

        assertEquals(GeocodingConfig.ORDEN_DEFECTO, cfg.ordenProveedores());
    }

    @Test
    void proveedorConocidoIgnoraMayusculasYEspacios() {
        assertTrue(GeocodingConfig.proveedorConocido(" GEOREF "));
        assertTrue(GeocodingConfig.proveedorConocido("nominatim"));
        assertTrue(!GeocodingConfig.proveedorConocido("google"));
        assertTrue(!GeocodingConfig.proveedorConocido(null));
    }

    private static List<String> nombres(GeocodingChain chain) {
        return chain.getProveedores().stream().map(GeocodingProvider::nombre).toList();
    }

    private static String valorEnv(String clave) {
        String valor = System.getenv(clave);
        return valor == null || valor.isBlank() ? null : valor.trim();
    }
}
