package com.java2nb.novel.core.cache.impl;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class TimedCacheValue<T> {
    private T value;
    @Getter
    private long expireAt;

    public TimedCacheValue(T value, long ttlSeconds) {
        this.value = value;
        this.expireAt = System.currentTimeMillis() + ttlSeconds * 1000;
    }

    public T getValue() {
        return isExpired() ? null : value;
    }

    @JsonIgnore
    public boolean isExpired() {
        return System.currentTimeMillis() > expireAt;
    }

}
