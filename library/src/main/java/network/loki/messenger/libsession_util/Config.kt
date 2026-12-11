package network.loki.messenger.libsession_util

import network.loki.messenger.libsession_util.pro.ProConfig
import java.time.Duration
import network.loki.messenger.libsession_util.protocol.ProProfileFeatures
import network.loki.messenger.libsession_util.util.BaseCommunityInfo
import network.loki.messenger.libsession_util.util.BlindedContact
import network.loki.messenger.libsession_util.util.ConfigPush
import network.loki.messenger.libsession_util.util.Contact
import network.loki.messenger.libsession_util.util.Conversation
import network.loki.messenger.libsession_util.util.ExpiryMode
import network.loki.messenger.libsession_util.util.GroupInfo
import network.loki.messenger.libsession_util.util.GroupMember
import network.loki.messenger.libsession_util.util.UserPic

typealias ConversationPriority = Long

const val PRIORITY_HIDDEN: ConversationPriority = -1L
const val PRIORITY_VISIBLE: ConversationPriority = 0L
const val PRIORITY_PINNED: ConversationPriority = 1L

sealed class Config(initialPointer: Long): LibSessionUtilCApi() {
    var pointer = initialPointer
        private set

    init {
        check(pointer != 0L) { "Pointer is null" }
    }

    abstract fun namespace(): Int

    private external fun free()

    protected fun finalize() {
        free()
    }
}

interface ReadableConfig {
    fun namespace(): Int
    fun needsPush(): Boolean
    fun needsDump(): Boolean
    fun activeHashes(): List<String>
}

interface MutableConfig : ReadableConfig {
    fun push(): ConfigPush
    fun dump(): ByteArray
    fun encryptionDomain(): String
    fun confirmPushed(seqNo: Long, hashes: Array<String>)
    fun dirty(): Boolean
}


interface ReadableContacts: ReadableConfig {
    fun get(accountId: String): Contact?
    fun all(): List<Contact>

    fun allBlinded(): List<BlindedContact>

    fun getBlinded(blindedId: String): BlindedContact?
}

interface MutableContacts : ReadableContacts, MutableConfig {
    fun getOrConstruct(accountId: String): Contact
    fun set(contact: Contact)
    fun erase(accountId: String): Boolean

    fun getOrConstructBlinded(
        communityServerUrl: String,
        communityServerPubKeyHex: String,
        blindedId: String
    ): BlindedContact
    fun setBlinded(contact: BlindedContact)
    fun eraseBlinded(communityServerUrl: String, blindedId: String)
}

interface ReadableUserProfile: ReadableConfig {
    fun getName(): String?
    fun getPic(): UserPic
    fun getProfileUpdatedSeconds(): Long
    fun getNtsPriority(): ConversationPriority
    fun getNtsExpiry(): ExpiryMode
    fun getCommunityMessageRequests(): Boolean
    fun isBlockCommunityMessageRequestsSet(): Boolean

    fun getProFeatures(): ProProfileFeatures
    fun getProConfig(): ProConfig?
    fun getProAccessExpiry(): Long?

    /**
     * Whether the subscription is auto-renewing, from synced config (key `A`, libsession #121).
     *
     * **Presence-only.** `setProAutoRenewing(false)` ERASES the key, so `false` here means either
     * "not auto-renewing" or "never written" — absent reads as terminal/unknown. Callers that need
     * to tell those apart cannot, through this API.
     */
    fun getProAutoRenewing(): Boolean

    /**
     * The account's grace period, from synced config (key `G`).
     *
     * How much longer the account is served PAST [getProAccessExpiry], so coverage ends at
     * `proAccessExpiry + proGracePeriod`. The expiry is the payment-due date and needs no adjustment
     * to be displayed — do not subtract this from it.
     *
     * Zero when unset, and zero is also what the backend sends when the subscription is not
     * auto-renewing — the two describe the same account and both give `E + 0 == E`, so there is
     * nothing for a presence check to disambiguate.
     */
    fun getProGracePeriod(): Duration

    /** When a refund was requested (unix seconds), or null if none (values >1 week old read as null). */
    fun getRefundRequested(): Long?

    /** The "purchase in flight" marker timestamp (unix seconds), or null (values >1 week old read as null). */
    fun getProPrepaid(): Long?

    /**
     * When to (re)request a Pro proof given [nowSeconds]: a value <= now means renew now, a future value
     * can be scheduled, null means no renewal needed. Not gated on autoRenewing (entitlement gates it).
     */
    fun getProRenewalTarget(nowSeconds: Long): Long?
}

interface MutableUserProfile : ReadableUserProfile, MutableConfig {
    fun setName(newName: String)

    /**
     * Called when setting a new user pic
     */
    fun setPic(userPic: UserPic)

    /**
     * Called when setting a re-uploaded pic
     */
    fun setReuploadedPic(userPic: UserPic)
    fun setNtsPriority(priority: ConversationPriority)
    fun setNtsExpiry(expiryMode: ExpiryMode)
    fun setCommunityMessageRequests(blocks: Boolean)

    fun removeProConfig()
    fun setProConfig(proConfig: ProConfig)
    fun setProBadge(proBadge: Boolean)
    fun setAnimatedAvatar(animatedAvatar: Boolean)
    fun setProAccessExpiry(epochSeconds: Long)
    fun removeProAccessExpiry()

    /** See [getProAutoRenewing] — writing `false` erases the key rather than storing it. */
    fun setProAutoRenewing(autoRenewing: Boolean)

    /** See [getProGracePeriod]. Write it from the SAME response that supplied the access expiry. */
    fun setProGracePeriod(grace: Duration)

    /** Record (epochSeconds) or clear (null) the "refund requested" flag; synced across devices. */
    fun setRefundRequested(epochSeconds: Long?)

    /** Record (epochSeconds) or clear (null) the "purchase in flight" marker; no-op if already Pro. */
    fun setProPrepaid(epochSeconds: Long?)
}

interface ReadableConversationVolatileConfig: ReadableConfig {
    fun getOneToOne(pubKeyHex: String): Conversation.OneToOne?

    fun getBlindedOneToOne(pubKeyHex: String): Conversation.BlindedOneToOne?

    fun getCommunity(baseUrl: String, room: String): Conversation.Community?
    fun getLegacyClosedGroup(groupId: String): Conversation.LegacyGroup?
    fun getClosedGroup(sessionId: String): Conversation.ClosedGroup?
    fun sizeOneToOnes(): Int
    fun sizeCommunities(): Int
    fun sizeLegacyClosedGroups(): Int
    fun size(): Int

    fun empty(): Boolean

    fun allOneToOnes(): List<Conversation.OneToOne>
    fun allBlindedOneToOnes(): List<Conversation.BlindedOneToOne>
    fun allCommunities(): List<Conversation.Community>
    fun allLegacyClosedGroups(): List<Conversation.LegacyGroup>
    fun allClosedGroups(): List<Conversation.ClosedGroup>
    fun all(): List<Conversation?>
}

interface MutableConversationVolatileConfig : ReadableConversationVolatileConfig, MutableConfig {
    fun getOrConstructOneToOne(pubKeyHex: String): Conversation.OneToOne
    fun eraseOneToOne(pubKeyHex: String): Boolean
    fun setOneToOne(o: Conversation.OneToOne)

    fun getOrConstructCommunity(baseUrl: String, room: String, pubKeyHex: String): Conversation.Community
    fun getOrConstructCommunity(baseUrl: String, room: String, pubKey: ByteArray): Conversation.Community
    fun eraseCommunity(community: Conversation.Community): Boolean
    fun eraseCommunity(baseUrl: String, room: String): Boolean
    fun setCommunity(o: Conversation.Community)

    fun getOrConstructLegacyGroup(groupId: String): Conversation.LegacyGroup
    fun eraseLegacyClosedGroup(groupId: String): Boolean
    fun setLegacyGroup(o: Conversation.LegacyGroup)

    fun getOrConstructClosedGroup(sessionId: String): Conversation.ClosedGroup
    fun eraseClosedGroup(sessionId: String): Boolean
    fun setClosedGroup(o: Conversation.ClosedGroup)

    fun getOrConstructedBlindedOneToOne(blindedId: String): Conversation.BlindedOneToOne
    fun eraseBlindedOneToOne(blindedId: String): Boolean
    fun setBlindedOneToOne(o: Conversation.BlindedOneToOne)

    fun set(conv: Conversation)
    fun eraseAll(predicate: (Conversation) -> Boolean): Int
}


interface ReadableUserGroupsConfig : ReadableConfig {
    fun getCommunityInfo(baseUrl: String, room: String): GroupInfo.CommunityGroupInfo?
    fun getLegacyGroupInfo(accountId: String): GroupInfo.LegacyGroupInfo?
    fun getClosedGroup(accountId: String): GroupInfo.ClosedGroupInfo?
    fun sizeCommunityInfo(): Long
    fun sizeLegacyGroupInfo(): Long
    fun sizeClosedGroup(): Long
    fun size(): Long
    fun all(): List<GroupInfo>
    fun allCommunityInfo(): List<GroupInfo.CommunityGroupInfo>
    fun allLegacyGroupInfo(): List<GroupInfo.LegacyGroupInfo>
    fun allClosedGroupInfo(): List<GroupInfo.ClosedGroupInfo>
    fun createGroup(): GroupInfo.ClosedGroupInfo
}

interface MutableUserGroupsConfig : ReadableUserGroupsConfig, MutableConfig {
    fun getOrConstructCommunityInfo(baseUrl: String, room: String, pubKeyHex: String): GroupInfo.CommunityGroupInfo
    fun getOrConstructLegacyGroupInfo(accountId: String): GroupInfo.LegacyGroupInfo
    fun getOrConstructClosedGroup(accountId: String): GroupInfo.ClosedGroupInfo
    fun set(groupInfo: GroupInfo)
    fun erase(groupInfo: GroupInfo)
    fun eraseCommunity(baseCommunityInfo: BaseCommunityInfo): Boolean
    fun eraseCommunity(server: String, room: String): Boolean
    fun eraseLegacyGroup(accountId: String): Boolean
    fun eraseClosedGroup(accountId: String): Boolean
}

interface ReadableGroupInfoConfig: ReadableConfig {
    fun id(): String
    fun getDeleteAttachmentsBefore(): Long?
    fun getDeleteBefore(): Long?
    fun getExpiryTimer(): Long
    fun getName(): String?
    fun getCreated(): Long?
    fun getProfilePic(): UserPic
    fun isDestroyed(): Boolean
    fun getDescription(): String
    fun storageNamespace(): Long
}

interface MutableGroupInfoConfig : ReadableGroupInfoConfig, MutableConfig {
    fun setCreated(createdAt: Long)
    fun setDeleteAttachmentsBefore(deleteBefore: Long)
    fun setDeleteBefore(deleteBefore: Long)
    fun setExpiryTimer(expireSeconds: Long)
    fun setName(newName: String)
    fun setDescription(newDescription: String)
    fun setProfilePic(newProfilePic: UserPic)
    fun destroyGroup()
}

interface ReadableGroupMembersConfig: ReadableConfig {
    fun all(): List<GroupMember>

    /**
     * Returns the [GroupMember] for the given [pubKeyHex] or null if it doesn't exist.
     * Note: exception will be thrown if the [pubKeyHex] is invalid. You can opt to use [getOrNull] instead
     */
    fun get(pubKeyHex: String): GroupMember?
    fun status(groupMember: GroupMember): GroupMember.Status
}

fun ReadableGroupMembersConfig.allWithStatus(): Sequence<Pair<GroupMember, GroupMember.Status>> {
    return all().asSequence().map { it to status(it) }
}

/**
 * Returns the [GroupMember] for the given [pubKeyHex] or null if it doesn't exist or is invalid
 */
fun ReadableGroupMembersConfig.getOrNull(pubKeyHex: String): GroupMember? {
    return runCatching {
        get(pubKeyHex)
    }.getOrNull()
}

interface MutableGroupMembersConfig : ReadableGroupMembersConfig, MutableConfig {
    fun getOrConstruct(pubKeyHex: String): GroupMember
    fun set(groupMember: GroupMember)
    fun erase(pubKeyHex: String): Boolean

    fun setPendingSend(pubKeyHex: String, pending: Boolean)
}

sealed class ConfigSig(pointer: Long) : Config(pointer)

interface ReadableGroupKeysConfig {
    fun groupKeys(): List<ByteArray>
    fun groupEncKey(): ByteArray
    fun needsDump(): Boolean
    fun dump(): ByteArray
    fun needsRekey(): Boolean
    fun pendingKey(): ByteArray?
    fun supplementFor(userSessionIds: List<String>): ByteArray
    fun pendingConfig(): ByteArray?
    fun activeHashes(): List<String>

    /**
     * The raw bytes of the currently active keys messages, keyed by message hash — the same messages
     * [activeHashes] names.
     *
     * Re-storing these bytes unchanged is what lets a NON-ADMIN repair a group whose keys have expired
     * from the swarm: a keys message is signed by an admin and padded from the group secret key, so it
     * cannot be regenerated, but bytes already held push back as-is and land on the same hash.
     *
     * Bytes are retained on LOAD, not on authorship, so a device that has just rekeyed holds nothing for
     * the message it created until it loads that message back. Entries are absent for messages loaded
     * before retention existed and for those whose bytes the retention rules dropped (see
     * [unretainedHashes]). A missing entry means "cannot recover this one" rather than an error.
     */
    fun activeKeyMessages(): Map<String, ByteArray>

    /**
     * Returns the active hashes whose message bytes the retention rules dropped. They are a subset of
     * [activeHashes] with no entry in [activeKeyMessages].
     *
     * These hashes stay active and should keep being renewed, but their messages should not be fetched
     * to get the bytes back, because loading them drops the bytes again.
     */
    fun unretainedHashes(): List<String>

    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): Pair<ByteArray, String>?
    fun keys(): List<ByteArray>
    fun subAccountSign(message: ByteArray, signingValue: ByteArray): GroupKeysConfig.SwarmAuth
    fun getSubAccountToken(sessionId: String, canWrite: Boolean = true, canDelete: Boolean = false): ByteArray
    fun currentGeneration(): Int
    fun size(): Int
}

interface MutableGroupKeysConfig : ReadableGroupKeysConfig {
    fun makeSubAccount(sessionId: String, canWrite: Boolean = true, canDelete: Boolean = false): ByteArray
    fun loadKey(message: ByteArray, hash: String, timestampMs: Long): Boolean
    fun loadAdminKey(adminKey: ByteArray)

    /**
     * This records the hash the storage server returned when this device re-stored the bytes of the keys
     * message [storedHash], from [activeKeyMessages].
     *
     * When the two differ, [returnedHash] takes the place of [storedHash] and the bytes move with it.
     * Without this, [storedHash] would stay active while missing from the swarm, and every check would
     * re-store the same bytes. It returns true if anything changed. Equal hashes, an empty
     * [returnedHash], or a [storedHash] that is not active change nothing.
     */
    fun replaceMessageHash(storedHash: String, returnedHash: String): Boolean
}

external fun createConfigObject(
    configName: String,
    ed25519SecretKey: ByteArray,
    initialDump: ByteArray?
): Long