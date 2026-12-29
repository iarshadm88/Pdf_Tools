package folix.tools

import folix.SafeSave
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.File
import java.security.SecureRandom

/** What people may do who know only the password that opens it. */
data class Rights(val print: Boolean = true, val copy: Boolean = true, val edit: Boolean = true, val notes: Boolean = true) {
    val isAll get() = print && copy && edit && notes
}

object Locks {
    /**
     * A copy that opens only with [password]. If something is not allowed, it takes [master] to allow it again.
     * Without one nobody can, but whoever can open the PDF may still make a copy without a lock.
     */
    fun lock(input: Input, target: File, password: String, rights: Rights = Rights(), master: String? = null, going: Going = Going()) = SafeSave.save(target, password) { temp ->
        require(password.isNotEmpty()) { "A password is needed" }
        input.opened { document ->
            input.allowed(document)
            going.at(0.3f)
            val allowed = AccessPermission().apply {
                setCanPrint(rights.print); setCanPrintDegraded(rights.print)
                setCanExtractContent(rights.copy)
                setCanModify(rights.edit); setCanAssembleDocument(rights.edit)
                setCanModifyAnnotations(rights.notes); setCanFillInForm(rights.notes || rights.edit)
            }
            // With one password for both, everybody would be the owner, who may do everything.
            val owner = when { rights.isAll -> password; !master.isNullOrEmpty() -> master; else -> ByteArray(24).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) } }
            document.protect(StandardProtectionPolicy(owner, password, allowed).apply { encryptionKeyLength = 256; isPreferAES = true })
            document.save(temp)
        }
        going.at(1f)
    }

    /** A copy that everybody can open. Returns what had not been allowed before. */
    fun unlock(input: Input, target: File, going: Going = Going()): List<String> {
        var more = emptyList<String>()
        SafeSave.save(target) { temp ->
            input.opened { document ->
                going.at(0.3f)
                val old = document.currentAccessPermission
                more = listOfNotNull("printing".takeIf { !old.canPrint() }, "copying text".takeIf { !old.canExtractContent() }, "editing".takeIf { !old.canModify() }, "adding notes".takeIf { !old.canModifyAnnotations() })
                document.isAllSecurityToBeRemoved = true
                document.save(temp)
            }
        }
        going.at(1f)
        return more
    }

    fun isLocked(input: Input) = input.opened { it.isEncrypted }
}
