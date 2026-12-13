package io.github.shubhkumar1.gatekeeper.gateway.service;

import java.io.IOException;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/** Cancels a response before buffering bytes beyond the configured limit. */
final class LimitedBodySubscriber implements BodySubscriber<byte[]> {
    private final BodySubscriber<byte[]> delegate = BodySubscribers.ofByteArray();
    private final long limit;
    private long received;
    private Flow.Subscription subscription;

    LimitedBodySubscriber(long limit) {
        this.limit = limit;
    }

    @Override public CompletionStage<byte[]> getBody() { return delegate.getBody(); }

    @Override public void onSubscribe(Flow.Subscription subscription) {
        this.subscription = subscription;
        delegate.onSubscribe(subscription);
    }

    @Override public void onNext(List<ByteBuffer> buffers) {
        for (ByteBuffer buffer : buffers) {
            received += buffer.remaining();
            if (received > limit) {
                subscription.cancel();
                delegate.onError(new IOException("Upstream response exceeds the configured limit"));
                return;
            }
        }
        delegate.onNext(buffers);
    }

    @Override public void onError(Throwable failure) { delegate.onError(failure); }

    @Override public void onComplete() { delegate.onComplete(); }
}
