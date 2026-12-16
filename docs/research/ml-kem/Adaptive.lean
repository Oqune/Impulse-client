import Lean

namespace Adaptive

-- Integer sufficient decoding windows from Stehle, Lemma 3.
def bad (bit : Bool) (z c d : Int) : Prop :=
  if bit then z + d < -832 ∨ 831 < z + d
  else z + c < -832 ∨ 832 < z + c

def envelope (z c d : Int) : Prop :=
  min (833-c) (832-d) ≤ z ∨ min (833+c) (833+d) ≤ -z

theorem exact_union (z c d : Int) :
    (bad false z c d ∨ bad true z c d) ↔ envelope z c d := by
  simp [bad, envelope]
  omega

theorem disjoint (z c d : Int) (hc : -104 ≤ c ∧ c ≤ 104)
    (hd : -104 ≤ d ∧ d ≤ 104) :
    ¬ (min (833-c) (832-d) ≤ z ∧ min (833+c) (833+d) ≤ -z) := by
  omega

-- One common envelope for every choice of the bit, on a list of coins.
abbrev Sample := Int × Int × Int

def count (p : Sample → Prop) [DecidablePred p] : List Sample → Nat
  | [] => 0
  | x :: xs => (if p x then 1 else 0) + count p xs

theorem count_bound (p e : Sample → Prop) [DecidablePred p] [DecidablePred e]
    (h : ∀ x, p x → e x) (xs : List Sample) : count p xs ≤ count e xs := by
  induction xs with
  | nil => simp [count]
  | cons x xs ih =>
    simp only [count]
    apply Nat.add_le_add _ ih
    by_cases hp : p x
    · simp [hp, h x hp]
    · simp [hp]

theorem uniform_bit_bound (xs : List Sample) (bit : Bool) :
    let p := fun x : Sample => bad bit x.1 x.2.1 x.2.2
    let e := fun x : Sample => envelope x.1 x.2.1 x.2.2
    ∀ [dp : DecidablePred p] [de : DecidablePred e], count p xs ≤ count e xs := by
  intro p e dp de
  apply count_bound
  intro x hx
  apply (exact_union _ _ _).mp
  cases bit
  · exact Or.inl hx
  · exact Or.inr hx

#print axioms exact_union
#print axioms disjoint
#print axioms uniform_bit_bound
end Adaptive
