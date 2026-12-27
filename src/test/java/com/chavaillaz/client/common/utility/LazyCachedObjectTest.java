package com.chavaillaz.client.common.utility;

import static java.lang.Thread.State.BLOCKED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("LazyCachedObject")
class LazyCachedObjectTest {

    private static final String VALUE = "Test";

    @Test
    @DisplayName("Creates the object once, with the supplier it was created with")
    void testWithParameterAtInstantiation() {
        LazyCachedObject<String> cachedObject = new LazyCachedObject<>(() -> VALUE);

        Optional<String> firstCall = cachedObject.get();
        assertThat(firstCall).contains(VALUE);

        Optional<String> secondCall = cachedObject.get();
        assertThat(secondCall).contains(VALUE);

        // Check that the same object has been used
        assertThat(secondCall).containsSame(firstCall.orElseThrow());
    }

    @Test
    @DisplayName("Creates the object once, with the supplier set afterwards")
    void testWithSupplierSetAfterwards() {
        LazyCachedObject<String> cachedObject = new LazyCachedObject<>();
        cachedObject.setSupplier(() -> VALUE);
        assertThat(cachedObject.get()).contains(VALUE);

        cachedObject.setSupplier(() -> "Other");
        assertThat(cachedObject.get()).contains(VALUE);
    }

    @Test
    @DisplayName("Creates the object once, with the supplier given to get it")
    void testWithParameterAtGet() {
        LazyCachedObject<String> cachedObject = new LazyCachedObject<>();
        assertThat(cachedObject.get()).isEmpty();

        String firstCall = cachedObject.get(() -> VALUE);
        assertThat(firstCall).isEqualTo(VALUE);

        // Give on purpose a new string instance in parameter
        String secondCall = cachedObject.get(() -> "Test");
        assertThat(secondCall).isEqualTo(VALUE);

        // Check that the same object has been used
        assertThat(secondCall).isSameAs(firstCall);
    }

    @Test
    @DisplayName("Gives a thread the object that another one is creating")
    void testCreationByAnotherThread() throws InterruptedException {
        LazyCachedObject<String> cachedObject = new LazyCachedObject<>();
        Thread asking = Thread.currentThread();
        CountDownLatch creating = new CountDownLatch(1);
        AtomicBoolean answered = new AtomicBoolean();
        CompletableFuture.runAsync(() -> cachedObject.get(() -> {
            creating.countDown();
            while (asking.getState() != BLOCKED && !answered.get()) {
                Thread.onSpinWait();
            }
            return VALUE;
        }));
        creating.await();

        Optional<String> object = cachedObject.get();
        answered.set(true);

        assertThat(object).contains(VALUE);
    }

}
