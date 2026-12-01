package com.pereiranord.book.core.folder

import android.app.Activity
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.pereiranord.book.core.apps.ApkVault
import kotlin.concurrent.thread

/**
 * Chamada pelo sistema durante a criação da pasta segura (Android 12+ exige estas etapas):
 * escolhe o modo "perfil de trabalho" e conclui a configuração dentro da pasta.
 */
class FolderSetupActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent?.action) {
            DevicePolicyManager.ACTION_GET_PROVISIONING_MODE -> {
                val result = Intent().putExtra(DevicePolicyManager.EXTRA_PROVISIONING_MODE, DevicePolicyManager.PROVISIONING_MODE_MANAGED_PROFILE)
                FolderAgent.secretFrom(intent)?.let { s ->
                    result.putExtra(DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE, android.os.PersistableBundle().apply { putString(FolderProtocol.ADMIN_SECRET, s) })
                }
                setResult(RESULT_OK, result)
            }
            else -> {
                // ADMIN_POLICY_COMPLIANCE / PROVISIONING_SUCCESSFUL
                FolderAgent.configure(this, FolderAgent.secretFrom(intent))
                setResult(RESULT_OK)
            }
        }
        finish()
    }
}

/**
 * Recebe os comandos do Book principal, DENTRO da pasta segura. Comandos que liberam, abrem,
 * instalam ou apagam precisam de assinatura HMAC válida, horário recente e nonce inédito.
 */
class FolderCommandActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Tela invisível: enquanto espera o Android pedir a confirmação de uma instalação,
        // deixa os toques passarem para o Book por baixo (senão a tela parece travada).
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        current = java.lang.ref.WeakReference(this)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        super.onDestroy()
    }

    private var pendingReturn = false

    override fun onResume() {
        super.onResume()
        if (!pendingReturn) return
        pendingReturn = false
        val grant = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        val withGrant = Intent(FolderProtocol.ACTION_RETURN).addCategory(Intent.CATEGORY_DEFAULT)
            .setData(FolderControlProvider.uri(this)).addFlags(grant or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(withGrant) }
            .recoverCatching { startActivity(Intent(FolderProtocol.ACTION_RETURN).addCategory(Intent.CATEGORY_DEFAULT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        window.decorView.postDelayed({ if (!isFinishing) finish() }, 300)
    }

    private fun toast(msg: String) = Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()

    private fun handle(intent: Intent?) {
        if (intent == null || !FolderAgent.isFolderSide(this)) { finish(); return }
        val cmd = runCatching { FolderProtocol.Cmd.valueOf(intent.getStringExtra(FolderProtocol.EXTRA_CMD) ?: "") }.getOrNull()
        if (cmd == null) { finish(); return }
        val pkg = intent.getStringExtra(FolderProtocol.EXTRA_PKG)
        val until = intent.getLongExtra(FolderProtocol.EXTRA_UNTIL, 0)
        val uris = buildList {
            intent.clipData?.let { c -> for (i in 0 until c.itemCount) c.getItemAt(i).uri?.let { add(it) } }
        }
        if (cmd.needsSignature) {
            val ts = intent.getLongExtra(FolderProtocol.EXTRA_TS, 0)
            val nonce = intent.getStringExtra(FolderProtocol.EXTRA_NONCE).orEmpty()
            val secret = FolderAgent.secret(this)
            val payload = FolderProtocol.payload(cmd, pkg, until, ts, nonce, uris.size)
            if (secret == null || nonce.isEmpty() || !FolderProtocol.verify(secret, payload, intent.getStringExtra(FolderProtocol.EXTRA_SIG), ts, System.currentTimeMillis()) || FolderAgent.seenNonce(this, nonce)) {
                toast("Pasta segura: comando recusado (não veio do seu Book).")
                finish(); return
            }
        }
        val label = intent.getStringExtra(FolderProtocol.EXTRA_LABEL) ?: pkg.orEmpty()
        when (cmd) {
            FolderProtocol.Cmd.FREEZE -> { FolderAgent.lockEnvironment(this); finish() }
            FolderProtocol.Cmd.UNFREEZE -> {
                // Chega aqui só depois da senha da pasta (o Android pede antes, se ela estiver trancada).
                // Sem quem pediu (veio depois da tela de senha): abre só por 60 s, até o Book
                // confirmar que voltou e está vigiando; senão tranca sozinho.
                FolderAgent.unfreezeAll(this, if (callingActivity != null) until else System.currentTimeMillis() + 60_000L)
                // Devolve ao Book de fora o canal de controle (permissão permanente só para ele)
                // e o estado da pasta.
                val grant = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                if (callingActivity != null) {
                    setResult(RESULT_OK, Intent().setData(FolderControlProvider.uri(this)).addFlags(grant).putExtras(FolderAgent.state(this)))
                    finish()
                } else {
                    // Chegou depois da tela de senha da pasta (o Android reabre o comando sem
                    // quem pediu): traz o Book de volta para a frente, já com o canal de controle.
                    // Espera esta tela ficar visível (o Android não deixa abrir outra antes).
                    pendingReturn = true
                }
            }
            FolderProtocol.Cmd.SET_LOCK -> {
                // Tela do próprio Android para criar a senha da pasta (separada da do celular).
                runCatching { startActivity(Intent(DevicePolicyManager.ACTION_SET_NEW_PASSWORD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { toast("Este aparelho não abriu a tela de senha da pasta.") }
                finish()
            }
            FolderProtocol.Cmd.CLONE -> {
                if (pkg != null && FolderAgent.cloneExisting(this, pkg)) {
                    FolderAgent.scheduleFreeze(this, until)
                    toast("\"$label\" clonado na pasta segura.")
                } else toast("Não foi possível clonar \"$label\".")
                finish()
            }
            FolderProtocol.Cmd.LAUNCH -> {
                if (pkg != null) {
                    FolderAgent.setHidden(this, pkg, false)
                    FolderAgent.scheduleFreeze(this, until)
                    val launch = packageManager.getLaunchIntentForPackage(pkg)
                    if (launch != null) startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) else toast("\"$label\" não está na pasta.")
                }
                finish()
            }
            FolderProtocol.Cmd.INSTALL -> install(uris, intent.getBooleanExtra(FolderProtocol.EXTRA_SPLIT, false), label, until)
            FolderProtocol.Cmd.UNINSTALL -> {
                if (pkg == null) { finish(); return }
                if (FolderAgent.isSystemApp(this, pkg)) {
                    FolderAgent.removeManaged(this, pkg)
                    // App do sistema: desinstalar pelo Android removeria a atualização dele no
                    // celular inteiro. Dentro da pasta, apaga os dados e esconde de vez.
                    FolderAgent.removeSystemApp(this, pkg)
                    toast("\"$label\" removido da pasta segura.")
                    finish()
                } else {
                    // App baixado: desinstala só da pasta (precisa estar visível para o Android achar).
                    // Só sai da lista de congelados se a pessoa confirmar. Esta tela fica aberta até
                    // o Android pedir a confirmação (ou desistir em 1 min).
                    FolderAgent.setHidden(this, pkg, false)
                    packageManager.packageInstaller.uninstall(pkg, FolderInstallReceiver.sender(this, 0, FolderInstallReceiver.OP_UNINSTALL, pkg))
                    finishLater()
                }
            }
            FolderProtocol.Cmd.DELETE_FOLDER -> { FolderAgent.removeFolder(this); finish() }
        }
    }

    /** Instala na pasta lendo o APK direto do Book principal (sem arquivo em claro). */
    private fun install(uris: List<Uri>, splitBundle: Boolean, label: String, until: Long) {
        if (uris.isEmpty()) { toast("Nada para instalar."); finish(); return }
        toast("Instalando \"$label\" na pasta segura…")
        FolderAgent.allowInstalls(this, true)
        thread(name = "book-folder-install") {
            try {
                val installer = packageManager.packageInstaller
                val sessionId = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
                installer.openSession(sessionId).use { session ->
                    if (splitBundle) {
                        contentResolver.openInputStream(uris[0])!!.use { ApkVault.writeParts(it, true, session) }
                    } else {
                        uris.forEachIndexed { i, u ->
                            contentResolver.openInputStream(u)!!.use { input ->
                                session.openWrite("part$i.apk", 0, -1).use { out -> input.copyTo(out, 256 * 1024); session.fsync(out) }
                            }
                        }
                    }
                    getSharedPreferences("folder_agent", MODE_PRIVATE).edit().putLong("pendingUntil", until).apply()
                    session.commit(FolderInstallReceiver.sender(this, sessionId, FolderInstallReceiver.OP_INSTALL))
                }
                runOnUiThread { finishLater() }
            } catch (e: Exception) {
                FolderAgent.allowInstalls(this, false)
                runOnUiThread { toast("Falha ao instalar na pasta: ${e.message ?: e.javaClass.simpleName}"); finish() }
            }
        }
    }

    /** Rede de segurança: se o Android não responder, não fica uma tela invisível aberta. */
    private fun finishLater() {
        window.decorView.postDelayed({ if (!isFinishing) finish() }, 60_000)
    }

    companion object {
        @Volatile private var current: java.lang.ref.WeakReference<FolderCommandActivity>? = null

        /** A confirmação do Android já abriu (ou terminou): a tela invisível pode fechar. */
        fun finishCurrent() {
            current?.get()?.let { a -> a.runOnUiThread { if (!a.isFinishing) a.finish() } }
        }
    }
}

/**
 * Resultado das instalações/desinstalações feitas na pasta. É um receptor (e não uma tela)
 * porque o resultado pode chegar com o Book fechado — o Android fecha o app quando a pessoa
 * dá a permissão "instalar apps desconhecidos" — e telas não podem abrir em segundo plano.
 */
class FolderInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!FolderAgent.isFolderSide(context)) return
        val op = intent.getStringExtra(EXTRA_OP) ?: OP_INSTALL
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let { confirm ->
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            FolderCommandActivity.finishCurrent()
            return
        }
        // Terminou (com sucesso ou não): bloqueia de novo instalações de fontes desconhecidas na pasta.
        if (op == OP_INSTALL) FolderAgent.allowInstalls(context, false)
        val msg = when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                val pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)
                if (pkg != null && op == OP_INSTALL) {
                    FolderAgent.addManaged(context, pkg)
                    // Só aparece se o ambiente continua aberto; senão já nasce escondido.
                    FolderAgent.setHidden(context, pkg, !FolderAgent.isOpen(context))
                }
                if (op == OP_UNINSTALL) intent.getStringExtra(EXTRA_PKG)?.let { FolderAgent.removeManaged(context, it) }
                if (op == OP_INSTALL) "Pronto: app instalado na pasta segura." else "App removido da pasta segura."
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> "Pasta segura: cancelado."
            else -> "Pasta segura: não concluído (${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: status})."
        }
        Toast.makeText(context.applicationContext, msg, Toast.LENGTH_LONG).show()
        FolderCommandActivity.finishCurrent()
    }

    companion object {
        const val EXTRA_OP = "op"
        const val OP_INSTALL = "install"
        const val OP_UNINSTALL = "uninstall"
        private const val EXTRA_PKG = "book.pkg"

        fun sender(c: Context, sessionId: Int, op: String, pkg: String? = null): android.content.IntentSender {
            val i = Intent(c, FolderInstallReceiver::class.java).setPackage(c.packageName).putExtra(EXTRA_OP, op)
            pkg?.let { i.putExtra(EXTRA_PKG, it) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val code = if (op == OP_INSTALL) sessionId else 900_000 + ((pkg?.hashCode() ?: 0) and 0xffff)
            return PendingIntent.getBroadcast(c, code, i, flags).intentSender
        }
    }
}


/**
 * Lado de FORA: recebe da pasta o aviso "senha da pasta digitada" e traz o Book para a frente.
 * Só aceita o canal de controle se ele for mesmo da pasta do Book (o Android confirma a
 * permissão); qualquer outro app que abra esta tela só consegue trazer o Book para a frente.
 */
class FolderReturnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.data?.let { uri ->
            val authority = uri.authority.orEmpty()
            if (authority.substringAfter('@') == "$packageName.folderctl") {
                val ok = runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION); true
                }.getOrDefault(false)
                if (ok) FolderClient.saveControl(this, uri)
            }
        }
        Environment.unlockReturned()
        startActivity(Intent(this, com.pereiranord.book.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        finish()
    }
}
