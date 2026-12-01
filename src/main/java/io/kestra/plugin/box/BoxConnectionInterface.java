package io.kestra.plugin.box;

import com.box.sdkgen.box.ccgauth.BoxCCGAuth;
import com.box.sdkgen.box.ccgauth.CCGConfig;
import com.box.sdkgen.box.developertokenauth.BoxDeveloperTokenAuth;
import com.box.sdkgen.box.jwtauth.BoxJWTAuth;
import com.box.sdkgen.box.jwtauth.JWTConfig;
import com.box.sdkgen.client.BoxClient;
import com.box.sdkgen.networking.auth.Authentication;
import com.box.sdkgen.networking.boxnetworkclient.BoxNetworkClient;
import com.box.sdkgen.networking.network.NetworkSession;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.Optional;

import okhttp3.Credentials;
import okhttp3.OkHttpClient;

import io.kestra.core.http.client.configurations.ProxyConfiguration;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContext;

/**
 * A task and a trigger have different base classes, so both declare the connection fields
 * and share only the client-building logic through this interface.
 */
public interface BoxConnectionInterface {
    Property<String> getClientId();

    Property<String> getClientSecret();

    Property<String> getEnterpriseId();

    Property<String> getUserId();

    Property<String> getDeveloperToken();

    Property<String> getJwtConfig();

    ProxyConfiguration getProxy();

    static BoxClient client(RunContext runContext, BoxConnectionInterface connection) throws Exception {
        var auth = authentication(runContext, connection);
        var client = new BoxClient(auth);
        var rProxy = renderProxy(runContext, connection.getProxy());
        if (rProxy.isEmpty()) {
            return client;
        }

        // BoxClient.withProxy retries a 407 forever on bad credentials, so the OkHttp client is built here instead.
        // Once https://github.com/box/box-java-sdk/issues/2126 is fixed, go back to BoxClient.withProxy and drop the okhttp compileOnly dependency.
        var defaultSession = client.getNetworkSession();
        var session = defaultSession.withNetworkClient(new BoxNetworkClient(httpClient(defaultSession, rProxy.get())));
        return new BoxClient.Builder(auth).networkSession(session).build();
    }

    record ProxySettings(String host, int port, String username, String password) {
        @Override
        public String toString() {
            return "ProxySettings[host=" + host + ", port=" + port + ", username=" + username + ", password=" + (password == null ? null : "****") + "]";
        }
    }

    private static OkHttpClient httpClient(NetworkSession session, ProxySettings proxy) {
        // built from the session's own OkHttp client, so it inherits exactly the direct client's timeouts
        var builder = ((BoxNetworkClient) session.getNetworkClient()).getHttpClient().newBuilder()
            .proxy(new Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxy.host(), proxy.port())))
            .addInterceptor(chain -> {
                try {
                    return chain.proceed(chain.request());
                } catch (IOException e) {
                    if (e.getMessage() != null && e.getMessage().contains("authenticate with proxy")) {
                        throw new IOException(
                            "Proxy authentication failed (407) for proxy " + proxy.host() + ":" + proxy.port()
                                + ": check proxy.username / proxy.password", e
                        );
                    }
                    throw e;
                }
            });

        if (proxy.username() != null && proxy.password() != null) {
            var credentials = Credentials.basic(proxy.username(), proxy.password());
            // give up after one attempt, otherwise OkHttp resends the same wrong credentials without end
            builder.proxyAuthenticator((route, response) -> response.request().header("Proxy-Authorization") != null
                ? null
                : response.request().newBuilder().header("Proxy-Authorization", credentials).build());
        }
        return builder.build();
    }

    private static Optional<ProxySettings> renderProxy(RunContext runContext, ProxyConfiguration proxy) throws Exception {
        if (proxy == null) {
            return Optional.empty();
        }

        var rAddress = runContext.render(proxy.getAddress()).as(String.class).filter(a -> !a.isBlank());
        if (rAddress.isEmpty()) {
            return Optional.empty();
        }

        var rType = runContext.render(proxy.getType()).as(Proxy.Type.class).orElse(Proxy.Type.DIRECT);
        if (rType != Proxy.Type.HTTP) {
            throw new IllegalArgumentException(
                "Box SDK only supports HTTP proxies: set proxy.type to HTTP (got " + rType + ")"
            );
        }

        var rPort = runContext.render(proxy.getPort()).as(Integer.class)
            .orElseThrow(() -> new IllegalArgumentException("proxy.port is required when proxy.address is set"));

        var rUsername = runContext.render(proxy.getUsername()).as(String.class).filter(u -> !u.isBlank());
        var rPassword = runContext.render(proxy.getPassword()).as(String.class).filter(p -> !p.isBlank());
        var withAuth = rUsername.isPresent() && rPassword.isPresent();
        return Optional.of(new ProxySettings(
            rAddress.get(),
            rPort,
            withAuth ? rUsername.get() : null,
            withAuth ? rPassword.get() : null
        ));
    }

    private static Authentication authentication(RunContext runContext, BoxConnectionInterface connection) throws Exception {
        var rDeveloperToken = runContext.render(connection.getDeveloperToken()).as(String.class);
        if (rDeveloperToken.isPresent()) {
            return new BoxDeveloperTokenAuth(rDeveloperToken.get());
        }

        var rEnterpriseId = runContext.render(connection.getEnterpriseId()).as(String.class);
        var rUserId = runContext.render(connection.getUserId()).as(String.class);

        var rJwtConfig = runContext.render(connection.getJwtConfig()).as(String.class);
        if (rJwtConfig.isPresent()) {
            var jwt = new BoxJWTAuth(JWTConfig.fromConfigJsonString(rJwtConfig.get()));
            // without a subject the JWT config's own enterprise ID is used
            if (rUserId.isPresent()) {
                jwt = jwt.withUserSubject(rUserId.get());
            } else if (rEnterpriseId.isPresent()) {
                jwt = jwt.withEnterpriseSubject(rEnterpriseId.get());
            }
            return jwt;
        }

        var rClientId = runContext.render(connection.getClientId()).as(String.class);
        var rClientSecret = runContext.render(connection.getClientSecret()).as(String.class);
        if (rClientId.isPresent() && rClientSecret.isPresent()) {
            var ccg = new BoxCCGAuth(new CCGConfig(rClientId.get(), rClientSecret.get()));
            if (rUserId.isPresent()) {
                ccg = ccg.withUserSubject(rUserId.get());
            } else if (rEnterpriseId.isPresent()) {
                ccg = ccg.withEnterpriseSubject(rEnterpriseId.get());
            } else {
                throw new IllegalArgumentException("Client credentials need either 'enterpriseId' or 'userId'");
            }
            return ccg;
        }

        throw new IllegalArgumentException(
            "No Box credentials: set 'developerToken', or 'jwtConfig', or 'clientId' + 'clientSecret' with 'enterpriseId' or 'userId'"
        );
    }
}
