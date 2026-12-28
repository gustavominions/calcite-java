package calcite.game;

import calcite.wire.NbtCodec.*;
import calcite.wire.PlayRespawnPackets.Experience;
import calcite.wire.PlayRespawnPackets.Health;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

/** Player vitals, FoodData and save fields from world/player_status.calx. */
public final class PlayerStatus {
    private int air = 300, frozen, score;
    private float health = 1F, absorption; // the synced living-entity default before loading vitals
    private boolean trackedHealthDirty;
    private int food = 20, foodTimer;
    private float saturation = 5F, exhaustion;
    private int xpLevel, xpTotal, xpSeed;
    private float xpProgress;
    private float sentHealth = -1.0e8F;
    private int sentFood = -99_999_999, sentXp = -99_999_999;
    private boolean sentSaturationZero = true;

    public PlayerStatus(float maxHealth) { setHealth(maxHealth, maxHealth); }

    public static PlayerStatus read(CompoundTag saved, float maxHealth) {
        var s = new PlayerStatus(maxHealth);
        if (saved == null) return s;
        var fields = saved.children();
        s.air = intOr(fields, "Air", 300);
        s.frozen = intOr(fields, "TicksFrozen", 0);
        s.absorption = floatOr(fields, "AbsorptionAmount", 0F);
        s.setHealth(floatOr(fields, "Health", maxHealth), maxHealth);
        s.xpProgress = floatOr(fields, "XpP", 0F);
        s.xpLevel = intOr(fields, "XpLevel", 0);
        s.xpTotal = intOr(fields, "XpTotal", 0);
        s.xpSeed = intOr(fields, "XpSeed", 0);
        s.score = intOr(fields, "Score", 0);
        s.food = intOr(fields, "foodLevel", 20);
        s.foodTimer = intOr(fields, "foodTickTimer", 0);
        s.saturation = floatOr(fields, "foodSaturationLevel", 5F);
        s.exhaustion = floatOr(fields, "foodExhaustionLevel", 0F);
        return s;
    }

    public CompoundTag write(CompoundTag prior) {
        var fields = new LinkedHashMap<>(prior.children());
        fields.put("Air", new ShortTag((short) air));
        if (frozen > 0) fields.put("TicksFrozen", new IntTag(frozen));
        else fields.remove("TicksFrozen");
        fields.put("Health", floatTag(health));
        fields.put("AbsorptionAmount", floatTag(absorption));
        fields.put("XpP", floatTag(xpProgress));
        fields.put("XpLevel", new IntTag(xpLevel));
        fields.put("XpTotal", new IntTag(xpTotal));
        fields.put("XpSeed", new IntTag(xpSeed));
        fields.put("Score", new IntTag(score));
        fields.put("foodLevel", new IntTag(food));
        fields.put("foodTickTimer", new IntTag(foodTimer));
        fields.put("foodSaturationLevel", floatTag(saturation));
        fields.put("foodExhaustionLevel", floatTag(exhaustion));
        return new CompoundTag(fields);
    }

    public int air() { return air; }
    public int frozen() { return frozen; }
    public float health() { return health; }
    public float absorption() { return absorption; }
    public int score() { return score; }
    public int food() { return food; }
    public float saturation() { return saturation; }
    public float exhaustion() { return exhaustion; }
    public int foodTimer() { return foodTimer; }
    public int xpSeed() { return xpSeed; }

    public void setAir(int air) { this.air = air; }
    public void setFrozen(int frozen) { this.frozen = frozen; }
    public void setAbsorption(float absorption) { this.absorption = absorption; }
    public void setScore(int score) { this.score = score; }
    public void setExperience(float progress, int level, int total, int seed) {
        xpProgress = progress;
        xpLevel = level;
        xpTotal = total;
        xpSeed = seed;
    }

    public Experience experience() { return new Experience(xpProgress, xpLevel, xpTotal); }

    public static int experienceToNextLevel(int level) {
        if (level >= 30) return 112 + (level - 30) * 9;
        if (level >= 15) return 37 + (level - 15) * 5;
        return 7 + level * 2;
    }

    /** Player.giveExperiencePoints; level-up sounds belong to the level owner. */
    public void giveExperiencePoints(int points) {
        if (points == 0) return;
        score += points;
        xpProgress += (float) points / experienceToNextLevel(xpLevel);
        xpTotal = Math.max(0, xpTotal + points);
        while (xpProgress < 0F) {
            float remaining = xpProgress * experienceToNextLevel(xpLevel);
            if (xpLevel > 0) {
                giveExperienceLevels(-1);
                xpProgress = 1F + remaining / experienceToNextLevel(xpLevel);
            } else {
                giveExperienceLevels(-1);
                xpProgress = 0F;
            }
        }
        while (xpProgress >= 1F) {
            xpProgress = (xpProgress - 1F) * experienceToNextLevel(xpLevel);
            giveExperienceLevels(1);
            xpProgress /= experienceToNextLevel(xpLevel);
        }
        sentXp = -1;
    }

    /** Player.giveExperienceLevels, without the owner's level-up sound. */
    public void giveExperienceLevels(int levels) {
        if (levels == 0) return;
        xpLevel = Math.clamp((long) xpLevel + levels, Integer.MIN_VALUE, Integer.MAX_VALUE);
        if (xpLevel < 0) {
            xpLevel = 0;
            xpProgress = 0F;
            xpTotal = 0;
        }
        sentXp = -1;
    }

    public void setHealth(float health, float maxHealth) {
        float next = Math.min(Math.max(health, 0F), maxHealth);
        if (next != this.health) trackedHealthDirty = true;
        this.health = next;
    }

    /** Drain the last value only during the eligible entity tracker phase, not SetHealth sync. */
    public OptionalDouble takeTrackedHealth() {
        if (!trackedHealthDirty) return OptionalDouble.empty();
        trackedHealthDirty = false;
        return OptionalDouble.of(health);
    }

    public void heal(float amount, float maxHealth) {
        if (health > 0F) setHealth(health + amount, maxHealth);
    }

    public void exhaust(float amount) { exhaustion = Math.min(exhaustion + amount, 40F); }

    public void eat(int nutrition, float modifier) { addFood(nutrition, (float) nutrition * modifier * 2F); }

    public void addFood(int amount, float saturation) {
        food = Math.clamp(food + amount, 0, 20);
        this.saturation = Math.min(Math.max(this.saturation + saturation, 0F), (float) food);
    }

    /** Set the two plugin-owned food fields without resetting exhaustion or the food timer. */
    public boolean setFood(int food, float saturation) {
        if (food < 0 || food > 20 || !(saturation >= 0 && saturation <= food))
            throw new IllegalArgumentException("invalid food status");
        if (this.food == food && this.saturation == saturation) return false;
        this.food = food;
        this.saturation = saturation;
        return true;
    }

    public void tickRegeneration(int tick, boolean peaceful, boolean regenerates, float maxHealth) {
        if(regenerationStep(tick,peaceful,regenerates,maxHealth))heal(1F,maxHealth);
    }

    /** Native peaceful step updates food/saturation before offering the heal to its owner. */
    public boolean regenerationStep(int tick,boolean peaceful,boolean regenerates,float maxHealth){
        if(!peaceful||!regenerates)return false;
        boolean healing=false;
        if(tick%20==0){
            healing=health<maxHealth;
            if(saturation<20F)saturation+=1F;
        }
        if(tick%10==0&&food<20)food++;
        return healing;
    }

    /** A true result requests one point of starvation damage from the combat owner. */
    public boolean tickFood(int difficulty, boolean regenerates, float maxHealth) {
        float fed=foodStep(difficulty,regenerates,maxHealth);
        if(fed>0)heal(fed,maxHealth);
        return fed<0;
    }

    /** Completes the food step; positive offers a heal, -1 requests starvation, zero does neither. */
    public float foodStep(int difficulty,boolean regenerates,float maxHealth) {
        if (exhaustion > 4F) {
            exhaustion -= 4F;
            if (saturation > 0F) saturation = Math.max(saturation - 1F, 0F);
            else if (difficulty != 0) food = Math.max(food - 1, 0);
        }
        boolean hurt = health > 0F && health < maxHealth;
        if (regenerates && saturation > 0F && hurt && food >= 20) {
            if (++foodTimer >= 10) {
                float spent = Math.min(saturation, 6F);
                exhaust(spent);
                foodTimer = 0;
                return spent/6F;
            }
        } else if (regenerates && food >= 18 && hurt) {
            if (++foodTimer >= 80) {
                exhaust(6F);
                foodTimer = 0;
                return 1F;
            }
        } else if (food <= 0) {
            if (++foodTimer >= 80) {
                foodTimer = 0;
                return health>10F||difficulty==3||health>1F&&difficulty==2?-1F:0F;
            }
        } else {
            foodTimer = 0;
        }
        return 0F;
    }

    /** Registry reentry creates a new Play listener, not a new player or a new XP balance. */
    public void invalidateRegistryListener(){sentXp=-1;sentHealth=-1F;sentFood=-1;}

    /** Saturation magnitude changes are silent unless they cross zero or another value changes. */
    public Optional<Health> pollHealth(boolean force) {
        boolean zero = saturation == 0F;
        if (!force && health == sentHealth && food == sentFood && zero == sentSaturationZero)
            return Optional.empty();
        sentHealth = health;
        sentFood = food;
        sentSaturationZero = zero;
        return Optional.of(new Health(health, food, saturation));
    }

    /** Observe total XP, including explicit invalidation by the experience grant methods. */
    public Optional<Experience> pollExperience() {
        if (xpTotal == sentXp) return Optional.empty();
        sentXp = xpTotal;
        return Optional.of(experience());
    }

    private static int intOr(Map<String,Tag> fields, String key, int fallback) {
        var tag = fields.get(key);
        if (tag instanceof FloatTag f) return (int) Math.floor(f.value());
        if (tag instanceof DoubleTag d) return (int) Math.floor(d.value());
        var n = MobEffects.number(tag);
        return n == null ? fallback : n.intValue();
    }

    private static float floatOr(Map<String,Tag> fields, String key, float fallback) {
        var n = MobEffects.number(fields.get(key));
        return n == null ? fallback : n.floatValue();
    }

    private static FloatTag floatTag(float value) { return new FloatTag(value == 0F ? 0F : value); }
}
