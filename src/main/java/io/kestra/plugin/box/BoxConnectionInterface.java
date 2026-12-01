package io.kestra.plugin.box;

import com.box.sdkgen.box.ccgauth.BoxCCGAuth;
import com.box.sdkgen.box.ccgauth.CCGConfig;
import com.box.sdkgen.box.developertokenauth.BoxDeveloperTokenAuth;
import com.box.sdkgen.box.jwtauth.BoxJWTAuth;
import com.box.sdkgen.box.jwtauth.JWTConfig;
import com.box.sdkgen.client.BoxClient;
import com.box.sdkgen.networking.proxyconfig.ProxyConfig;

import java.net.Proxy;
import java.util.Optional;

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
        var client = authenticatedClient(runContext, connection);
        var rProxy = toBoxProxy(runContext, connection.getProxy());
        return rProxy.isPresent() ? client.withProxy(rProxy.get()) : client;
    }

    private static Optional<ProxyConfig> toBoxProxy(RunContext runContext, ProxyConfiguration proxy) throws Exception {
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

        var rHost = rAddress.get().contains(":") && !rAddress.get().startsWith("[") ? "[" + rAddress.get() + "]" : rAddress.get();
        var builder = new ProxyConfig.Builder("http://" + rHost + ":" + rPort);

        var rUsername = runContext.render(proxy.getUsername()).as(String.class);
        var rPassword = runContext.render(proxy.getPassword()).as(String.class);
        if (rUsername.isPresent() && rPassword.isPresent()) {
            builder.username(rUsername.get()).password(rPassword.get());
        }
        return Optional.of(builder.build());
    }

    private static BoxClient authenticatedClient(RunContext runContext, BoxConnectionInterface connection) throws Exception {
        var rDeveloperToken = runContext.render(connection.getDeveloperToken()).as(String.class);
        if (rDeveloperToken.isPresent()) {
            return new BoxClient(new BoxDeveloperTokenAuth(rDeveloperToken.get()));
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
            return new BoxClient(jwt);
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
            return new BoxClient(ccg);
        }

        throw new IllegalArgumentException(
            "No Box credentials: set 'developerToken', or 'jwtConfig', or 'clientId' + 'clientSecret' with 'enterpriseId' or 'userId'"
        );
    }
}
