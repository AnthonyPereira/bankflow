package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.rocksdb.Options;
import org.rocksdb.RocksDB;

class BoundedRocksDbConfigTests {

    @Test
    void appliesBoundsAndReleasesCache() {
        RocksDB.loadLibrary();
        var setter = new BoundedRocksDbConfig();
        try (var options = new Options()) {
            setter.setConfig("store", options, Map.of());

            assertThat(options.writeBufferSize())
                    .isEqualTo(BoundedRocksDbConfig.WRITE_BUFFER_BYTES);
            assertThat(options.maxWriteBufferNumber())
                    .isEqualTo(BoundedRocksDbConfig.WRITE_BUFFER_COUNT);
            assertThat(options.maxOpenFiles()).isEqualTo(BoundedRocksDbConfig.MAX_OPEN_FILES);
            setter.close("store", options);
        }
    }
}
