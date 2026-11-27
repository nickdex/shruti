package dev.shruti.capture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The transport is generic, so URL validation must accept any HTTPS endpoint the caller chooses
 * while still refusing anything that could leak credentials or silently retarget delivery.
 *
 * Space discovery reuses the configured connection's credentials, so its path and cache scope are
 * the security boundary: discovery must stay on the configured host, never accept an absolute URL
 * from JavaScript, and never persist or return the bearer token itself.
 */
public class ShrutiCommandTransportPluginTest {

    @Test
    public void acceptsAnHttpsEndpointWithoutANetworkDependentPath() {
        assertEquals(
            "https://smriti.example.com/api/command",
            ShrutiCommandTransportPlugin.normalizedEndpointUrl("https://smriti.example.com/api/command")
        );
        assertEquals(
            "https://smriti.example.com/",
            ShrutiCommandTransportPlugin.normalizedEndpointUrl("https://smriti.example.com/")
        );
        assertEquals(
            "https://smriti.example.com:8443/custom/path",
            ShrutiCommandTransportPlugin.normalizedEndpointUrl("https://smriti.example.com:8443/custom/path")
        );
    }

    @Test
    public void rejectsNonHttpsEndpoints() {
        assertNull(ShrutiCommandTransportPlugin.normalizedEndpointUrl("http://smriti.example.com/api/command"));
        assertNull(ShrutiCommandTransportPlugin.normalizedEndpointUrl("ftp://smriti.example.com/api/command"));
        assertNull(ShrutiCommandTransportPlugin.normalizedEndpointUrl("smriti.example.com/api/command"));
    }

    @Test
    public void rejectsEndpointsThatWouldLeakOrRetargetTheRequest() {
        assertNull(ShrutiCommandTransportPlugin.normalizedEndpointUrl("https://user:secret@smriti.example.com/api/command"));
        assertNull(ShrutiCommandTransportPlugin.normalizedEndpointUrl("https://smriti.example.com/api/command?target=other"));
        assertNull(ShrutiCommandTransportPlugin.normalizedEndpointUrl("https://smriti.example.com/api/command#fragment"));
        assertNull(ShrutiCommandTransportPlugin.normalizedEndpointUrl("https:///api/command"));
        assertNull(ShrutiCommandTransportPlugin.normalizedEndpointUrl("https:opaque"));
    }

    @Test
    public void rejectsBlankEndpoints() {
        assertNull(ShrutiCommandTransportPlugin.normalizedEndpointUrl(null));
        assertNull(ShrutiCommandTransportPlugin.normalizedEndpointUrl("   "));
        assertNull(ShrutiCommandTransportPlugin.normalizedEndpointUrl(""));
    }

    @Test
    public void acceptsOnlySameOriginAbsoluteSpacePaths() {
        assertTrue(ShrutiCommandTransportPlugin.isSafeSpacePath("/api/spaces"));
        assertTrue(ShrutiCommandTransportPlugin.isSafeSpacePath("/api/spaces/"));
        assertTrue(ShrutiCommandTransportPlugin.isSafeSpacePath("/api/v2/spaces"));

        assertFalse(ShrutiCommandTransportPlugin.isSafeSpacePath(null));
        assertFalse(ShrutiCommandTransportPlugin.isSafeSpacePath(""));
        assertFalse(ShrutiCommandTransportPlugin.isSafeSpacePath("   "));
        assertFalse(ShrutiCommandTransportPlugin.isSafeSpacePath("api/spaces"));
        assertFalse(ShrutiCommandTransportPlugin.isSafeSpacePath("//evil.example/api/spaces"));
        assertFalse(ShrutiCommandTransportPlugin.isSafeSpacePath("https://evil.example/api/spaces"));
        assertFalse(ShrutiCommandTransportPlugin.isSafeSpacePath("/api/spaces?target=evil"));
        assertFalse(ShrutiCommandTransportPlugin.isSafeSpacePath("/api/spaces#fragment"));
        assertFalse(ShrutiCommandTransportPlugin.isSafeSpacePath("/api/../secret"));
        assertFalse(ShrutiCommandTransportPlugin.isSafeSpacePath("/api/./spaces"));
        assertFalse(ShrutiCommandTransportPlugin.isSafeSpacePath("/api\\spaces"));
    }

    @Test
    public void buildsTheSpacesUrlOnTheConfiguredOrigin() {
        assertEquals(
            "https://smriti.example.com/api/spaces",
            ShrutiCommandTransportPlugin.spacesUrl(
                "https://smriti.example.com/api/command",
                "/api/spaces"
            )
        );
        assertEquals(
            "https://smriti.example.com:8443/api/spaces",
            ShrutiCommandTransportPlugin.spacesUrl(
                "https://smriti.example.com:8443/custom/command",
                "/api/spaces"
            )
        );
        assertEquals(
            "https://smriti.example.com/api/v2/spaces",
            ShrutiCommandTransportPlugin.spacesUrl(
                "https://smriti.example.com/api/command",
                "/api/v2/spaces"
            )
        );
    }

    @Test
    public void refusesSpaceUrlsThatWouldLeaveTheConfiguredOrigin() {
        assertNull(ShrutiCommandTransportPlugin.spacesUrl(
            "https://smriti.example.com/api/command",
            "https://evil.example/api/spaces"
        ));
        assertNull(ShrutiCommandTransportPlugin.spacesUrl(
            "https://smriti.example.com/api/command",
            "//evil.example/api/spaces"
        ));
        assertNull(ShrutiCommandTransportPlugin.spacesUrl(
            "https://smriti.example.com/api/command",
            "/api/spaces?target=evil"
        ));
        assertNull(ShrutiCommandTransportPlugin.spacesUrl(
            "https://smriti.example.com/api/command",
            "/api/spaces#fragment"
        ));
        assertNull(ShrutiCommandTransportPlugin.spacesUrl(
            "http://smriti.example.com/api/command",
            "/api/spaces"
        ));
    }

    @Test
    public void cacheScopeIsAStableDigestThatNeverContainsTheToken() {
        String token = "shruti-secret-token";
        String scope = ShrutiCommandTransportPlugin.cacheScope(token);

        assertEquals(64, scope.length());
        assertTrue(scope.matches("[0-9a-f]+"));
        assertFalse(scope.contains(token));
        assertEquals(scope, ShrutiCommandTransportPlugin.cacheScope(token));
        assertNotEquals(scope, ShrutiCommandTransportPlugin.cacheScope("another-token"));
    }

    @Test
    public void responseBodiesNeverEchoTheBearerToken() {
        assertEquals(
            "{\"error\":\"[REDACTED] is not valid\"}",
            ShrutiCommandTransportPlugin.redactBearerToken(
                "{\"error\":\"shruti-secret-token is not valid\"}",
                "shruti-secret-token"
            )
        );
        assertEquals(
            "{\"ok\":true}",
            ShrutiCommandTransportPlugin.redactBearerToken("{\"ok\":true}", "shruti-secret-token")
        );
    }
}
