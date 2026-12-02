package io.kestra.plugin.box;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.box.sdkgen.networking.baseurls.BaseUrls;
import com.box.sdkgen.networking.boxnetworkclient.BoxNetworkClient;

import io.kestra.core.http.client.configurations.ProxyConfiguration;
import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.plugin.box.files.Get;

import jakarta.inject.Inject;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@KestraTest
class BoxConnectionTest {
    @Inject
    private RunContextFactory runContextFactory;

    private Get.GetBuilder<?, ?> task() {
        return Get.builder().fileId(Property.ofValue("1"));
    }

    @Test
    void developerToken() throws Exception {
        var task = task().developerToken(Property.ofValue("token")).build();

        assertThat(BoxConnectionInterface.client(runContextFactory.of(), task), notNullValue());
    }

    @Test
    void clientCredentialsWithEnterprise() throws Exception {
        var task = task()
            .clientId(Property.ofValue("id"))
            .clientSecret(Property.ofValue("secret"))
            .enterpriseId(Property.ofValue("1234"))
            .build();

        assertThat(BoxConnectionInterface.client(runContextFactory.of(), task), notNullValue());
    }

    @Test
    void clientCredentialsNeedASubject() {
        var task = task().clientId(Property.ofValue("id")).clientSecret(Property.ofValue("secret")).build();

        var e = assertThrows(IllegalArgumentException.class, () -> BoxConnectionInterface.client(runContextFactory.of(), task));
        assertThat(e.getMessage(), containsString("enterpriseId"));
    }

    @Test
    void noCredentials() {
        var e = assertThrows(IllegalArgumentException.class, () -> BoxConnectionInterface.client(runContextFactory.of(), task().build()));
        assertThat(e.getMessage(), containsString("No Box credentials"));
    }

    @Test
    void noProxy() throws Exception {
        var client = BoxConnectionInterface.client(runContextFactory.of(), task().developerToken(Property.ofValue("token")).build());

        assertThat(client.getNetworkSession().getNetworkClient() instanceof BoxNetworkClient, is(true));
        assertThat(client.getNetworkSession().getProxyConfig(), nullValue());
    }

    @Test
    @Timeout(60)
    void emptyAddressMeansNoProxy() throws Exception {
        try (var proxyServer = new FakeProxy(InetAddress.getLoopbackAddress(), "user", "pass"); var origin = new FakeProxy(InetAddress.getLoopbackAddress(), "user", "pass", true)) {
            var proxy = ProxyConfiguration.builder().type(Property.ofValue(Proxy.Type.HTTP)).address(Property.ofValue("")).port(Property.ofValue(proxyServer.port())).build();
            var task = task().developerToken(Property.ofValue("token")).proxy(proxy).build();
            var client = BoxConnectionInterface.client(runContextFactory.of(), task)
                .withCustomBaseUrls(new BaseUrls.Builder().baseUrl("https://127.0.0.1:" + origin.port()).build());

            assertThrows(Exception.class, () -> client.getUsers().getUserMe());

            // the call goes straight to the origin and never to the configured proxy
            assertThat(origin.connections.get() > 0, is(true));
            assertThat(proxyServer.connections.get(), is(0));
        }
    }

    @Test
    @Timeout(60)
    void ipv6ProxyAddress() throws Exception {
        var ipv6Loopback = InetAddress.getByName("::1");
        assumeTrue(canBind(ipv6Loopback), "IPv6 loopback is not available");

        try (var proxyServer = new FakeProxy(ipv6Loopback, "user", "pass")) {
            var proxy = ProxyConfiguration.builder()
                .type(Property.ofValue(Proxy.Type.HTTP))
                .address(Property.ofValue("::1"))
                .port(Property.ofValue(proxyServer.port()))
                .username(Property.ofValue("user"))
                .password(Property.ofValue("pass"))
                .build();
            var task = task().developerToken(Property.ofValue("token")).proxy(proxy).build();
            var client = BoxConnectionInterface.client(runContextFactory.of(), task)
                .withCustomBaseUrls(new BaseUrls.Builder().baseUrl("https://box.invalid").build());

            assertThrows(Exception.class, () -> client.getUsers().getUserMe());

            assertThat(proxyServer.authenticatedRequests.isEmpty(), is(false));
        }
    }

    private static boolean canBind(InetAddress address) {
        try (var ignored = new ServerSocket(0, 1, address)) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Test
    @Timeout(60)
    void blankProxyPasswordSendsNoCredentials() throws Exception {
        // the fake proxy would accept "user:" if it were sent
        try (var proxyServer = new FakeProxy(InetAddress.getLoopbackAddress(), "user", "")) {
            var task = task().developerToken(Property.ofValue("token")).proxy(proxyServer.configuration("")).build();
            var client = BoxConnectionInterface.client(runContextFactory.of(), task);

            assertThrows(Exception.class, () -> client.getUsers().getUserMe());

            assertThat(proxyServer.authenticatedRequests.isEmpty(), is(true));
            assertThat(proxyServer.rejectedRequests.isEmpty(), is(false));
        }
    }

    @Test
    void socksProxyRejected() {
        var proxy = ProxyConfiguration.builder()
            .type(Property.ofValue(Proxy.Type.SOCKS))
            .address(Property.ofValue("localhost"))
            .port(Property.ofValue(1080))
            .build();
        var task = task().developerToken(Property.ofValue("token")).proxy(proxy).build();

        var e = assertThrows(IllegalArgumentException.class, () -> BoxConnectionInterface.client(runContextFactory.of(), task));
        assertThat(e.getMessage(), containsString("proxy.type to HTTP"));
    }

    @Test
    void directTypeWithAddressRejected() {
        var proxy = ProxyConfiguration.builder()
            .address(Property.ofValue("localhost"))
            .port(Property.ofValue(3128))
            .build();
        var task = task().developerToken(Property.ofValue("token")).proxy(proxy).build();

        var e = assertThrows(IllegalArgumentException.class, () -> BoxConnectionInterface.client(runContextFactory.of(), task));
        assertThat(e.getMessage(), containsString("proxy.type to HTTP"));
    }

    @Test
    void missingPortRejected() {
        var proxy = ProxyConfiguration.builder()
            .type(Property.ofValue(Proxy.Type.HTTP))
            .address(Property.ofValue("localhost"))
            .build();
        var task = task().developerToken(Property.ofValue("token")).proxy(proxy).build();

        var e = assertThrows(IllegalArgumentException.class, () -> BoxConnectionInterface.client(runContextFactory.of(), task));
        assertThat(e.getMessage(), containsString("proxy.port"));
    }

    @Test
    @Timeout(60)
    void developerTokenGoesThroughAuthenticatedProxy() throws Exception {
        try (var proxyServer = new FakeProxy(InetAddress.getLoopbackAddress(), "user", "pass")) {
            var task = task().developerToken(Property.ofValue("token")).proxy(proxyServer.configuration()).build();
            var client = BoxConnectionInterface.client(runContextFactory.of(), task);

            assertThrows(Exception.class, () -> client.getUsers().getUserMe());

            assertThat(proxyServer.authenticatedRequests, hasItem(startsWith("CONNECT api.box.com:443")));
        }
    }

    @Test
    @Timeout(60)
    void clientCredentialsTokenCallGoesThroughAuthenticatedProxy() throws Exception {
        try (var proxyServer = new FakeProxy(InetAddress.getLoopbackAddress(), "user", "pass")) {
            var task = task()
                .clientId(Property.ofValue("id"))
                .clientSecret(Property.ofValue("secret"))
                .enterpriseId(Property.ofValue("1234"))
                .proxy(proxyServer.configuration())
                .build();
            var client = BoxConnectionInterface.client(runContextFactory.of(), task);

            // the only call made is the token request, so the proxy seeing it proves the auth class uses the proxied session
            assertThrows(Exception.class, () -> client.getUsers().getUserMe());

            assertThat(proxyServer.authenticatedRequests, hasItem(startsWith("CONNECT api.box.com:443")));
        }
    }

    @Test
    @Timeout(60)
    void wrongProxyCredentialsFailInsteadOfLooping() throws Exception {
        try (var proxyServer = new FakeProxy(InetAddress.getLoopbackAddress(), "user", "pass")) {
            var task = task().developerToken(Property.ofValue("token")).proxy(proxyServer.configuration("hunter2")).build();
            var client = BoxConnectionInterface.client(runContextFactory.of(), task);

            var e = assertThrows(Exception.class, () -> client.getUsers().getUserMe());

            var message = new StringBuilder();
            for (Throwable t = e; t != null; t = t.getCause()) {
                message.append(t.getMessage()).append('\n');
            }
            assertThat(message.toString(), containsString("Proxy authentication failed (407)"));
            assertThat(message.toString(), not(containsString("hunter2")));
            assertThat(proxyServer.authenticatedRequests.isEmpty(), is(true));
            assertThat(proxyServer.rejectedRequests.size() <= 10, is(true));
        }
    }

    // Answers 407 until it receives the expected Basic credentials, then records the request and answers 502 so no traffic leaves the JVM.
    private static final class FakeProxy implements AutoCloseable {
        final List<String> authenticatedRequests = new CopyOnWriteArrayList<>();
        final List<String> rejectedRequests = new CopyOnWriteArrayList<>();
        final AtomicInteger connections = new AtomicInteger();
        private final boolean closeOnAccept;
        private final ServerSocket server;
        private final String expected;

        FakeProxy(InetAddress bindAddress, String username, String password) throws IOException {
            this(bindAddress, username, password, false);
        }

        // closeOnAccept makes a plain socket fail a TLS handshake immediately instead of stalling until the read timeout
        FakeProxy(InetAddress bindAddress, String username, String password, boolean closeOnAccept) throws IOException {
            this.closeOnAccept = closeOnAccept;
            this.expected = "Basic " + Base64.getEncoder().encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
            this.server = new ServerSocket(0, 50, bindAddress);
            var acceptor = new Thread(this::acceptLoop, "fake-proxy");
            acceptor.setDaemon(true);
            acceptor.start();
        }

        int port() {
            return server.getLocalPort();
        }

        ProxyConfiguration configuration() {
            return configuration("pass");
        }

        ProxyConfiguration configuration(String password) {
            return ProxyConfiguration.builder()
                .type(Property.ofValue(Proxy.Type.HTTP))
                .address(Property.ofValue("127.0.0.1"))
                .port(Property.ofValue(server.getLocalPort()))
                .username(Property.ofValue("user"))
                .password(Property.ofValue(password))
                .build();
        }

        private void acceptLoop() {
            while (!server.isClosed()) {
                try {
                    var socket = server.accept();
                    connections.incrementAndGet();
                    if (closeOnAccept) {
                        socket.close();
                        continue;
                    }
                    var handler = new Thread(() -> handle(socket), "fake-proxy-conn");
                    handler.setDaemon(true);
                    handler.start();
                } catch (IOException e) {
                    return;
                }
            }
        }

        private void handle(Socket socket) {
            try (socket) {
                var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                var out = socket.getOutputStream();
                String requestLine;
                while ((requestLine = reader.readLine()) != null && !requestLine.isEmpty()) {
                    String auth = null;
                    String line;
                    while ((line = reader.readLine()) != null && !line.isEmpty()) {
                        if (line.regionMatches(true, 0, "Proxy-Authorization:", 0, 20)) {
                            auth = line.substring(20).trim();
                        }
                    }
                    String response;
                    if (expected.equals(auth)) {
                        authenticatedRequests.add(requestLine);
                        response = "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                    } else {
                        rejectedRequests.add(requestLine);
                        response = "HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=\"test\"\r\nContent-Length: 0\r\n\r\n";
                    }
                    out.write(response.getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    if (auth != null && expected.equals(auth)) {
                        return;
                    }
                }
            } catch (IOException ignored) {
                // client closed the connection
            }
        }

        @Override
        public void close() throws IOException {
            server.close();
        }
    }
}
