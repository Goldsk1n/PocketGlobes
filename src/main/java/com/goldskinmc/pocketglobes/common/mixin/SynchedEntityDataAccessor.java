package com.goldskinmc.pocketglobes.common.mixin;

import net.minecraft.network.syncher.SynchedEntityData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** An entity's synced values by id: a creature stand-in whose value went back to its default reads the default here. */
@Mixin(SynchedEntityData.class)
public interface SynchedEntityDataAccessor {
	@Accessor("itemsById")
	SynchedEntityData.DataItem<?>[] pocketglobes$items();
}
