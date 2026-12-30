package org.joupen.repository;

import org.joupen.database.TransactionManager;
import org.joupen.repository.impl.GlobalAccessWindowRepositoryDbImpl;
import org.joupen.repository.impl.GlobalAccessWindowRepositoryInMemoryImpl;
import org.joupen.utils.JoupenProperties;

public class GlobalAccessWindowRepositoryFactory {
    public static GlobalAccessWindowRepository getRepository(TransactionManager transactionManager) {
        if (JoupenProperties.useSql) {
            if (transactionManager == null) {
                throw new IllegalStateException("TransactionManager must be provided when useSql is true");
            }
            return new GlobalAccessWindowRepositoryDbImpl(transactionManager);
        }
        return new GlobalAccessWindowRepositoryInMemoryImpl();
    }
}
