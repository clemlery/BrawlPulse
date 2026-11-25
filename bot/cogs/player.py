import logging

import discord
from discord import app_commands
from discord.ext import commands

from services.api_client import ApiClient, parse_brawlhalla_id

logger = logging.getLogger(__name__)


class Player(commands.Cog):
    def __init__(self, bot: commands.Bot) -> None:
        self.bot = bot
        self.api = ApiClient()

    @app_commands.command(name="add", description="Start tracking a Brawlhalla player")
    @app_commands.describe(
        brawlhalla_id="Brawlhalla ID of the player",
        steam_id="Steam ID of the player (17-digit number)",
    )
    async def add(
        self,
        interaction: discord.Interaction,
        brawlhalla_id: str | None = None,
        steam_id: str | None = None,
    ) -> None:
        if (brawlhalla_id is None) == (steam_id is None):
            await interaction.response.send_message(
                "❌ Provide exactly one of `brawlhalla_id` or `steam_id`.",
                ephemeral=True,
            )
            return

        if brawlhalla_id is not None:
            parsed_id = parse_brawlhalla_id(brawlhalla_id)
            if parsed_id is None:
                await interaction.response.send_message(
                    "❌ Invalid Brawlhalla ID. It must be a positive number.",
                    ephemeral=True,
                )
                return
            await interaction.response.defer()
            result = await self.api.add_player(brawlhalla_id=parsed_id)
            not_found_message = "❌ No Brawlhalla player has this ID."
        else:
            steam_id = steam_id.strip()
            if not steam_id.isdigit() or len(steam_id) != 17:
                await interaction.response.send_message(
                    "❌ Invalid Steam ID. It must be a 17-digit number.",
                    ephemeral=True,
                )
                return
            await interaction.response.defer()
            result = await self.api.add_player(steam_id=int(steam_id))
            not_found_message = "❌ This Steam ID is not linked to a Brawlhalla account."

        if result["success"]:
            data = result["data"]
            already_tracked = result["status"] == 200
            embed = discord.Embed(
                title="ℹ️ Already tracked" if already_tracked else "✅ Player added",
                description=(
                    f"**{data['currentName']}** is already being tracked."
                    if already_tracked
                    else f"**{data['currentName']}** is now being tracked."
                ),
                color=discord.Color.blue() if already_tracked else discord.Color.green(),
            )
            embed.add_field(name="Brawlhalla ID", value=str(data["brawlhallaId"]), inline=True)
            if data.get("steamId") is not None:
                embed.add_field(name="Steam ID", value=str(data["steamId"]), inline=True)
            await interaction.followup.send(embed=embed)
        elif result["error"] == "not_found":
            await interaction.followup.send(not_found_message, ephemeral=True)
        elif result["error"] == "unavailable":
            await interaction.followup.send(
                "⚠️ Brawlhalla API is currently unavailable. Please try again later.",
                ephemeral=True,
            )
        else:
            logger.warning("/add failed: %s", result.get("message"))
            await interaction.followup.send(
                "❌ An unexpected error occurred. Please try again.",
                ephemeral=True,
            )

    @app_commands.command(name="remove", description="Stop tracking a Brawlhalla player")
    @app_commands.describe(brawlhalla_id="Brawlhalla ID of the player to remove")
    async def remove(self, interaction: discord.Interaction, brawlhalla_id: str) -> None:
        parsed_id = parse_brawlhalla_id(brawlhalla_id)
        if parsed_id is None:
            await interaction.response.send_message(
                "❌ Invalid Brawlhalla ID. It must be a positive number.",
                ephemeral=True,
            )
            return

        await interaction.response.defer()
        result = await self.api.remove_player(parsed_id)

        if result["success"]:
            embed = discord.Embed(
                title="✅ Player removed",
                description=f"Player `{parsed_id}` is no longer being tracked.",
                color=discord.Color.orange(),
            )
            await interaction.followup.send(embed=embed)
        elif result["error"] == "not_found":
            await interaction.followup.send(
                f"ℹ️ Player `{parsed_id}` is not currently tracked.",
                ephemeral=True,
            )
        else:
            logger.warning("/remove failed: %s", result.get("message"))
            await interaction.followup.send(
                "❌ An unexpected error occurred. Please try again.",
                ephemeral=True,
            )


async def setup(bot: commands.Bot) -> None:
    await bot.add_cog(Player(bot))
