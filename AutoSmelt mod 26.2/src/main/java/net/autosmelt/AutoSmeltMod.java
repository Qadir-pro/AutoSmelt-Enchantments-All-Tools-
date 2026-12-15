package net.autosmelt;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTabOutput;
import net.fabricmc.fabric.api.loot.v3.LootTableEvents;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class AutoSmeltMod implements ModInitializer {
	public static final String MOD_ID = "autosmelt";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	public static final ResourceKey<Enchantment> AUTO_SMELT_KEY = ResourceKey.create(
		Registries.ENCHANTMENT,
		Identifier.fromNamespaceAndPath(MOD_ID, "auto_smelt")
	);

	@Override
	public void onInitialize() {
		LOGGER.info("Initializing Auto Smelt Enchantment for Minecraft 26.2");

		// Register loot drops modification
		LootTableEvents.MODIFY_DROPS.register((table, context, drops) -> {
			// Handle survival structure chest loot
			if (!context.hasParameter(LootContextParams.BLOCK_STATE)) {
				handleChestLoot(table, context, drops);
				return;
			}

			// Handle block breaking with Auto Smelt tool
			handleBlockDrops(context, drops);
		});

		// Add enchanted book only to the INGREDIENTS creative tab
		CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(AutoSmeltMod::addEnchantedBook);
	}

	private static void addEnchantedBook(FabricCreativeModeTabOutput output) {
		output.getContext().holders().lookup(Registries.ENCHANTMENT).ifPresent(lookup -> {
			lookup.get(AUTO_SMELT_KEY).ifPresent(holder -> {
				ItemStack book = EnchantmentHelper.createBook(new EnchantmentInstance(holder, 1));
				output.accept(book);
			});
		});
	}

	private static void handleChestLoot(Holder<LootTable> table, LootContext context, List<ItemStack> drops) {
		float chance = 0.0f;
		if (table.is(BuiltInLootTables.NETHER_BRIDGE)) {
			chance = 0.25f; // 25% in Nether fortress chests
		} else if (table.is(BuiltInLootTables.BASTION_TREASURE)) {
			chance = 0.35f; // 35% in Bastion treasure chests
		} else if (table.is(BuiltInLootTables.BASTION_OTHER)
				|| table.is(BuiltInLootTables.BASTION_BRIDGE)
				|| table.is(BuiltInLootTables.BASTION_HOGLIN_STABLE)) {
			chance = 0.20f; // 20% in other Bastion chests
		} else if (table.is(BuiltInLootTables.ANCIENT_CITY)
				|| table.is(BuiltInLootTables.ANCIENT_CITY_ICE_BOX)) {
			chance = 0.25f; // 25% in Ancient City (Warden city) chests
		} else if (table.is(BuiltInLootTables.SIMPLE_DUNGEON)
				|| table.is(BuiltInLootTables.ABANDONED_MINESHAFT)) {
			chance = 0.15f; // 15% in dungeons/mineshafts
		}

		if (chance > 0.0f && context.getRandom().nextFloat() < chance) {
			// Check if drops already contain this enchanted book to avoid duplicates
			for (ItemStack item : drops) {
				ItemEnchantments stored = item.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
				for (Holder<Enchantment> ench : stored.keySet()) {
					if (ench.is(AUTO_SMELT_KEY)) {
						return;
					}
				}
			}

			ServerLevel level = context.getLevel();
			if (level != null) {
				level.registryAccess().lookup(Registries.ENCHANTMENT).ifPresent(lookup -> {
					lookup.get(AUTO_SMELT_KEY).ifPresent(holder -> {
						drops.add(EnchantmentHelper.createBook(new EnchantmentInstance(holder, 1)));
					});
				});
			}
		}
	}

	private static void handleBlockDrops(LootContext context, List<ItemStack> drops) {
		// Check tool in mainhand
		ItemInstance toolInstance = context.getOptionalParameter(LootContextParams.TOOL);
		if (!(toolInstance instanceof ItemStack tool) || tool.isEmpty()) {
			return;
		}

		// Check for Auto Smelt enchantment and Silk Touch exclusion
		ItemEnchantments enchantments = tool.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
		boolean hasAutoSmelt = false;
		boolean hasSilkTouch = false;

		for (Holder<Enchantment> holder : enchantments.keySet()) {
			if (holder.is(AUTO_SMELT_KEY)) {
				hasAutoSmelt = true;
			}
			if (holder.is(Enchantments.SILK_TOUCH)) {
				hasSilkTouch = true;
			}
		}

		// Do not smelt if tool does not have Auto Smelt or has Silk Touch
		if (!hasAutoSmelt || hasSilkTouch) {
			return;
		}

		ServerLevel level = context.getLevel();
		if (level == null) {
			return;
		}

		RecipeManager recipeManager = level.recipeAccess();
		List<ItemStack> newDrops = new ArrayList<>();
		boolean modified = false;

		for (ItemStack drop : drops) {
			if (drop.isEmpty()) {
				continue;
			}

			Optional<RecipeHolder<SmeltingRecipe>> recipeOpt = recipeManager.getRecipeFor(
				RecipeType.SMELTING,
				new SingleRecipeInput(drop),
				level
			);

			if (recipeOpt.isPresent()) {
				SmeltingRecipe recipe = recipeOpt.get().value();
				ItemStack singleResult = recipe.assemble(new SingleRecipeInput(drop));

				if (!singleResult.isEmpty()) {
					modified = true;
					int totalCount = drop.getCount() * singleResult.getCount();
					int maxStack = singleResult.getOrDefault(DataComponents.MAX_STACK_SIZE, 64);

					while (totalCount > 0) {
						int toAdd = Math.min(totalCount, maxStack);
						newDrops.add(singleResult.copyWithCount(toAdd));
						totalCount -= toAdd;
					}
					continue;
				}
			}

			// If no smelting recipe, keep the original drop as is
			newDrops.add(drop);
		}

		if (modified) {
			drops.clear();
			drops.addAll(newDrops);

			// Spawn small flame particles and subtle smoke puff to show instant smelting
			Vec3 origin = context.getOptionalParameter(LootContextParams.ORIGIN);
			if (origin != null) {
				level.sendParticles(ParticleTypes.SMALL_FLAME, origin.x, origin.y + 0.3, origin.z, 8, 0.25, 0.25, 0.25, 0.04);
				level.sendParticles(ParticleTypes.SMOKE, origin.x, origin.y + 0.3, origin.z, 4, 0.15, 0.15, 0.15, 0.02);
				level.playSound(null, origin.x, origin.y, origin.z, SoundEvents.FIRECHARGE_USE, SoundSource.BLOCKS, 0.35f, 1.8f);
			}
		}
	}
}
