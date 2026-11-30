package com.apkzero.app.di

import android.content.Context
import androidx.room.Room
import com.apkzero.data.HistoryRepository
import com.apkzero.data.db.ApkZeroDatabase
import com.apkzero.data.db.HistoryDao
import com.apkzero.data.prefs.SecureSettingsStore
import com.apkzero.data.signatures.SignatureRepository
import com.apkzero.data.storage.SafStorageManager
import com.apkzero.engine.builder.StreamingApkRebuilder
import com.apkzero.engine.dependency.DependencyGraphAnalyzer
import com.apkzero.engine.detector.IntegrityGuardDetector
import com.apkzero.engine.detector.MultiSignalAdDetector
import com.apkzero.engine.importer.ApkImporter
import com.apkzero.engine.signer.ApkZeroSigner
import com.apkzero.engine.signer.KeystoreManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ApkZeroDatabase =
        Room.databaseBuilder(context, ApkZeroDatabase::class.java, "apk_zero.db")
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    fun provideHistoryDao(db: ApkZeroDatabase): HistoryDao = db.historyDao()

    @Provides
    @Singleton
    fun provideSecureSettingsStore(@ApplicationContext context: Context): SecureSettingsStore =
        SecureSettingsStore(context)

    @Provides
    @Singleton
    fun provideSafStorageManager(@ApplicationContext context: Context): SafStorageManager =
        SafStorageManager(context)

    @Provides
    @Singleton
    fun provideSignatureRepository(
        @ApplicationContext context: Context,
        settingsStore: SecureSettingsStore
    ): SignatureRepository = SignatureRepository(context, settingsStore)

    @Provides
    @Singleton
    fun provideHistoryRepository(dao: HistoryDao): HistoryRepository = HistoryRepository(dao)

    @Provides
    @Singleton
    fun provideApkImporter(): ApkImporter = ApkImporter()

    @Provides
    @Singleton
    fun provideIntegrityGuardDetector(): IntegrityGuardDetector = IntegrityGuardDetector()

    @Provides
    @Singleton
    fun provideMultiSignalAdDetector(guard: IntegrityGuardDetector): MultiSignalAdDetector =
        MultiSignalAdDetector(guard)

    @Provides
    @Singleton
    fun provideDependencyGraphAnalyzer(): DependencyGraphAnalyzer = DependencyGraphAnalyzer()

    @Provides
    @Singleton
    fun provideStreamingApkRebuilder(analyzer: DependencyGraphAnalyzer): StreamingApkRebuilder =
        StreamingApkRebuilder(dependencyAnalyzer = analyzer)

    @Provides
    @Singleton
    fun provideKeystoreManager(@ApplicationContext context: Context): KeystoreManager =
        KeystoreManager(File(context.filesDir, "keystore"))

    @Provides
    @Singleton
    fun provideApkZeroSigner(): ApkZeroSigner = ApkZeroSigner()
}
