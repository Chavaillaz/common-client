package com.chavaillaz.client.common.utility;

import java.util.Optional;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

/**
 * Cached object that is lazily initialised (on demand).
 * Threads may share it: the object is created once, and a thread asking for it meanwhile waits for it.
 *
 * @param <T> The type of the object to store
 */
public class LazyCachedObject<T> {

    private @Nullable T object;
    private @Nullable Supplier<T> supplier;

    /**
     * Creates a new lazy cached object without supplier, which {@link #setSupplier(Supplier)} or each call of
     * {@link #get(Supplier)} gives.
     */
    public LazyCachedObject() {
        // There is nothing to keep yet
    }

    /**
     * Creates a new lazy cached object.
     *
     * @param supplier The supplier to be called when getting the object for the first time
     */
    public LazyCachedObject(Supplier<T> supplier) {
        this.supplier = supplier;
    }

    /**
     * Sets the supplier to be called when getting the object for the first time. An object already created stays.
     *
     * @param supplier The supplier, or {@code null} for {@link #get()} to create nothing
     */
    public synchronized void setSupplier(@Nullable Supplier<T> supplier) {
        this.supplier = supplier;
    }

    /**
     * Gets the object and, if it's not present, tries to initialize it (if the supplier has already been set).
     * Returns {@link Optional#empty()} in case the object has not been initialized yet and the supplier is not set.
     *
     * @return The object wrapped into an {@link Optional}
     * @see #get(Supplier)
     */
    public synchronized Optional<T> get() {
        if (object == null && supplier != null) {
            return Optional.of(get(supplier));
        } else {
            return Optional.ofNullable(object);
        }
    }

    /**
     * Gets the object and tries to initialize it, if it's not present, using the given supplier.
     *
     * @param supplier The supplier to be used to create the object instance
     * @return The object
     */
    public synchronized T get(Supplier<T> supplier) {
        if (object == null) {
            object = supplier.get();
        }
        return object;
    }

}
