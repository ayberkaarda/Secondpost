package dev.secondpost.tenants;

import dev.secondpost.tenants.ApiKeys.KeyView;
import dev.secondpost.web.ApiException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
class KeyService {

    static final int MAX_KEYS = 100;

    private final Tenancy tenancy;
    private final ApiKeys keys;

    KeyService(Tenancy tenancy, ApiKeys keys) {
        this.tenancy = tenancy;
        this.keys = keys;
    }

    List<KeyView> list(long tenant) {
        return tenancy.read(tenant, () -> keys.list(tenant));
    }

    MeController.Me describe(Caller caller) {
        return tenancy.read(caller.tenant(), () -> keys.describe(caller));
    }

    /** Creates a key, as long as the tenant does not have too many. */
    NewKey create(long tenant, String name, Role role) {
        return tenancy.write(tenant, () -> {
            tenancy.lock(tenant);
            if (keys.list(tenant).size() >= MAX_KEYS) {
                throw new ApiException(
                        HttpStatus.CONFLICT,
                        "too_many_keys",
                        "A tenant has at most %d keys. Revoke one.".formatted(MAX_KEYS));
            }
            NewKey key = NewKey.random();
            keys.add(tenant, key, name, role);
            return key;
        });
    }

    /** Revokes a key, but never the last one that could create another. */
    void revoke(long tenant, String id) {
        tenancy.write(tenant, () -> {
            tenancy.lock(tenant);
            List<KeyView> working = keys.list(tenant);
            KeyView revoked = working.stream()
                    .filter(key -> key.id().equals(id))
                    .findFirst()
                    .orElseThrow(() -> ApiException.notFound("working key", id));
            if (revoked.role() == Role.ADMIN
                    && working.stream().filter(key -> key.role() == Role.ADMIN).count() == 1) {
                throw new ApiException(
                        HttpStatus.CONFLICT, "last_admin_key", "This is the last admin key. Create another one first.");
            }
            keys.revoke(tenant, id);
            return revoked;
        });
    }
}
