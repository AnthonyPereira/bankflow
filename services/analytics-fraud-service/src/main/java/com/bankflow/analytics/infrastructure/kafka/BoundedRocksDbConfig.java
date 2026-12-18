package com.bankflow.analytics.infrastructure.kafka;

import java.util.Map;
import org.apache.kafka.streams.state.RocksDBConfigSetter;
import org.rocksdb.BlockBasedTableConfig;
import org.rocksdb.Cache;
import org.rocksdb.LRUCache;
import org.rocksdb.Options;

/**
 * Borne la mémoire de RocksDB pour un conteneur de 512 Mo : un cache de blocs partagé par tous les
 * magasins (16 Mo, comptant aussi index et filtres), deux tampons d'écriture de 4 Mo et un nombre
 * de fichiers ouverts limité. Le cache est partagé et libéré à la fermeture du dernier magasin.
 */
public class BoundedRocksDbConfig implements RocksDBConfigSetter {

    static final long BLOCK_CACHE_BYTES = 16L * 1024 * 1024;
    static final long WRITE_BUFFER_BYTES = 4L * 1024 * 1024;
    static final int WRITE_BUFFER_COUNT = 2;
    static final int MAX_OPEN_FILES = 100;

    private static Cache sharedCache;
    private static int users;

    @Override
    public void setConfig(String storeName, Options options, Map<String, Object> configs) {
        var tableConfig =
                options.tableFormatConfig() instanceof BlockBasedTableConfig existing
                        ? existing
                        : new BlockBasedTableConfig();
        tableConfig.setBlockCache(acquireCache());
        tableConfig.setCacheIndexAndFilterBlocks(true);
        options.setTableFormatConfig(tableConfig);
        options.setWriteBufferSize(WRITE_BUFFER_BYTES);
        options.setMaxWriteBufferNumber(WRITE_BUFFER_COUNT);
        options.setMaxOpenFiles(MAX_OPEN_FILES);
    }

    @Override
    public void close(String storeName, Options options) {
        releaseCache();
    }

    private static synchronized Cache acquireCache() {
        if (sharedCache == null) {
            sharedCache = new LRUCache(BLOCK_CACHE_BYTES);
        }
        users++;
        return sharedCache;
    }

    private static synchronized void releaseCache() {
        if (users > 0 && --users == 0 && sharedCache != null) {
            sharedCache.close();
            sharedCache = null;
        }
    }
}
