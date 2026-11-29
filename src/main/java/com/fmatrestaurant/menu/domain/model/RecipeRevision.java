package com.fmatrestaurant.menu.domain.model;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.fmatrestaurant.menu.domain.exception.Fields;
import com.fmatrestaurant.menu.domain.exception.InvalidFieldException;
import org.hibernate.annotations.ColumnDefault;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * A published definition of a recipe: its text and its ingredient lines (REQ-MENU-REC-001,
 * REQ-MENU-REC-003). It never changes after it is created, so the options that reference it by
 * recipe and revision keep resolving the same definition (INV-MENU-008).
 */
@Entity
@Table(name = "recipe_revision", uniqueConstraints = @UniqueConstraint(name = "uk_recipe_revision",
		columnNames = { "recipe_id", "revision" }))
public class RecipeRevision {

	/** Maximum length of the name, matching the database column. */
	public static final int NAME_MAX_LENGTH = 255;

	/** Maximum length of the description, matching the database column. */
	public static final int DESCRIPTION_MAX_LENGTH = 1000;

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@ManyToOne(fetch = FetchType.EAGER, optional = false)
	@JoinColumn(name = "recipe_id", nullable = false)
	private Recipe recipe;

	@Column(nullable = false)
	private int revision;

	@Column(nullable = false, length = NAME_MAX_LENGTH)
	private String name;

	@Column(nullable = false, length = DESCRIPTION_MAX_LENGTH)
	private String description;

	@Column(nullable = false, columnDefinition = "text")
	private String instructions;

	/**
	 * Availability of the recipe as Inventory communicated it (RF-DISP-01.CA1); false until Inventory communicates
	 * it. Only the event of Inventory changes it, with a bulk update, so the entity never writes it back.
	 */
	@Column(nullable = false, updatable = false)
	@ColumnDefault("false")
	private boolean isAvailable;

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
	@JoinColumn(name = "revision_id", nullable = false)
	@OrderColumn(name = "position")
	private List<ComponentIngredient> ingredients = new ArrayList<>();

	protected RecipeRevision() {
		// Required by JPA.
	}

	/**
	 * @throws InvalidFieldException if a text is missing, blank or too long, or there are no ingredients
	 */
	public RecipeRevision(Recipe recipe, int revision, String name, String description, String instructions,
			List<ComponentIngredient> ingredients) {
		this.name = Fields.text("/name", "recipe name", name, NAME_MAX_LENGTH);
		this.description = Fields.text("/description", "recipe description", description, DESCRIPTION_MAX_LENGTH);
		this.instructions = Fields.text("/instructions", "recipe instructions", instructions, Integer.MAX_VALUE);
		if (ingredients == null || ingredients.isEmpty()) {
			throw new InvalidFieldException("/ingredients", "A recipe must have at least one ingredient");
		}
		this.recipe = recipe;
		this.revision = revision;
		this.ingredients.addAll(ingredients);
	}

	/**
	 * A new revision is the same content source, so it keeps the availability Inventory communicated for the recipe
	 * until Inventory evaluates the new content.
	 */
	public void inheritAvailability(RecipeRevision previous) {
		this.isAvailable = previous.isAvailable;
	}

	public UUID getId() {
		return id;
	}

	public Recipe getRecipe() {
		return recipe;
	}

	public int getRevision() {
		return revision;
	}

	public String getName() {
		return name;
	}

	public String getDescription() {
		return description;
	}

	public String getInstructions() {
		return instructions;
	}

	public boolean isAvailable() {
		return isAvailable;
	}

	/** The ingredient lines, in the order they were sent. */
	public List<ComponentIngredient> getIngredients() {
		return List.copyOf(ingredients);
	}

	/**
	 * Whether both revisions define the same recipe: the same texts and the same ingredient lines, in the same order,
	 * with the same article and quantity (RF-REC-04.CA3). The number, the recipe, the availability and the name and
	 * unit that Inventory reported for each article do not count.
	 */
	public boolean sameContentAs(RecipeRevision other) {
		if (!name.equals(other.name) || !description.equals(other.description)
				|| !instructions.equals(other.instructions) || ingredients.size() != other.ingredients.size()) {
			return false;
		}
		for (int i = 0; i < ingredients.size(); i++) {
			if (!ingredients.get(i).sameLineAs(other.ingredients.get(i))) {
				return false;
			}
		}
		return true;
	}

}
