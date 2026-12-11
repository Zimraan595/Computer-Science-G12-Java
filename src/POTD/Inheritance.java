package POTD;

class Person
{
    private String name;
    private int age;
    private String address;

    public Person(String name, int age, String address) {
        this.name = name;
        this.age = age;
        this.address = address;
    }
}

// How can we make the Student class inherit from class Person?
class Student2 extends Person
{
    private int id;
    private double gpa;

    Student2(String name, int age, String address, int id, double gpa) {
        super(name, age, address);
        this.id = id;
        this.gpa = gpa;
    }

    public int getId()      { return id; }
    public double getGpa()  { return gpa; }

    public String toString()
    {
        return super.toString() + ", id " + id + ", GPA " + gpa;
    }
}

public class Inheritance
{
    public static void main(String[] args)
    {
        Student2 s = new Student2();
        System.out.println(s instanceof Student2);
        System.out.println(s instanceof Person);

    }
}
