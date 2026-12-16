package com.goldskinmc.pocketglobes.common.mixin.client;

import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A particle's motion, gravity and collisions, to make one at the giant outside view's scale. */
@Mixin(Particle.class)
public interface ParticleAccessor {
	@Accessor("xd")
	double pocketglobes$xd();

	@Accessor("xd")
	void pocketglobes$setXd(double v);

	@Accessor("yd")
	double pocketglobes$yd();

	@Accessor("yd")
	void pocketglobes$setYd(double v);

	@Accessor("zd")
	double pocketglobes$zd();

	@Accessor("zd")
	void pocketglobes$setZd(double v);

	@Accessor("gravity")
	float pocketglobes$gravity();

	@Accessor("gravity")
	void pocketglobes$setGravity(float v);

	@Accessor("hasPhysics")
	void pocketglobes$setHasPhysics(boolean v);
}
